import Foundation
import WebKit
import Riffle
import ReadiumShared
import ReadiumNavigator

// MARK: - IosContinuousEpubSchemeHandler

/// WKURLSchemeHandler serving EPUB resources for the iOS Continuous multi-WebView reader.
///
/// URL space (all under the `riffle-epub` scheme):
///   riffle-epub://pub/<href>          → publication resource (HTML chapters, images, fonts, CSS)
///   riffle-epub://readium-css/<name>  → ReadiumCSS static files from the Readium Navigator bundle
///   riffle-epub://app-fonts/<name>    → app-bundled reader fonts (Literata, Merriweather, OpenDyslexic)
///
/// HTML resources under `pub/` are passed through `htmlTransformer` before serving so the CSS
/// injection and user-preference variables are applied at the byte level — identical to Android's
/// `ContinuousStyleInjector.injectInto` path via `ChapterWebView.shouldInterceptRequest`.
final class IosContinuousEpubSchemeHandler: NSObject, WKURLSchemeHandler {

    static let scheme = "riffle-epub"

    var publication: Publication?

    /// Applied to every HTML/XHTML resource before it is served.
    /// Receives (href, rawHtml) and returns the transformed HTML.
    var htmlTransformer: ((String, String) -> String)?

    /// Pre-transformed XHTML bytes to serve on cold open, keyed by normalised chapter href.
    /// Set by IosContinuousScrollView.primeWithCachedHeight before initialize() loads the first chapter.
    var cachedChapterData: [String: Data] = [:]

    // Task tracking: ObjectIdentifier(task) → still-active flag.
    // Both sides run on the main thread (WebKit calls start/stop on main), so no lock needed.
    private var activeTasks: [ObjectIdentifier: Bool] = [:]

    // MARK: - WKURLSchemeHandler

    func webView(_ webView: WKWebView, start urlSchemeTask: WKURLSchemeTask) {
        let taskId = ObjectIdentifier(urlSchemeTask)
        activeTasks[taskId] = true

        guard let url = urlSchemeTask.request.url else {
            urlSchemeTask.didFailWithError(makeError("No URL in request"))
            activeTasks.removeValue(forKey: taskId)
            return
        }

        let host = url.host ?? ""
        let path = (url.path.removingPercentEncoding ?? url.path)

        Task { @MainActor [weak self] in
            guard let self, self.activeTasks[taskId] == true else { return }
            do {
                let (data, mimeType): (Data, String)
                switch host {
                case "pub":
                    (data, mimeType) = try await self.servePublicationResource(path: path)
                case "readium-css":
                    (data, mimeType) = try self.serveReadiumCss(name: self.leafName(path))
                case "app-fonts":
                    (data, mimeType) = try self.serveAppFont(name: self.leafName(path))
                default:
                    throw self.makeError("Unknown host: \(host)")
                }
                guard self.activeTasks[taskId] == true else { return }
                let response = URLResponse(
                    url: url,
                    mimeType: mimeType,
                    expectedContentLength: data.count,
                    textEncodingName: "utf-8"
                )
                urlSchemeTask.didReceive(response)
                urlSchemeTask.didReceive(data)
                urlSchemeTask.didFinish()
            } catch {
                guard self.activeTasks[taskId] == true else { return }
                urlSchemeTask.didFailWithError(error)
            }
            self.activeTasks.removeValue(forKey: taskId)
        }
    }

    func webView(_ webView: WKWebView, stop urlSchemeTask: WKURLSchemeTask) {
        activeTasks[ObjectIdentifier(urlSchemeTask)] = false
    }

    // MARK: - Resource serving

    private func servePublicationResource(path: String) async throws -> (Data, String) {
        let href = path.hasPrefix("/") ? String(path.dropFirst()) : path
        let isHtml = ["html", "xhtml", "htm"].contains((href as NSString).pathExtension.lowercased())

        // Cold-open fast path: serve pre-transformed bytes from cache (bypasses EPUB zip read).
        // Clear after use so sub-resources (images, CSS) fall through to the normal pub path.
        if isHtml, let cached = cachedChapterData[normalizeHref(href)] {
            cachedChapterData.removeValue(forKey: normalizeHref(href))
            return (cached, mimeType(for: href))
        }

        guard let pub = publication else {
            throw makeError("No publication loaded")
        }
        let allLinks = pub.readingOrder + pub.resources
        guard let link = allLinks.first(where: { normalizeHref($0.href) == normalizeHref(href) }) else {
            throw makeError("Resource not found: \(href)", code: 404)
        }
        guard let resource = pub.get(link) else {
            throw makeError("Cannot open resource: \(href)")
        }
        guard case .success(var data) = await resource.read() else {
            throw makeError("Cannot read resource: \(href)")
        }
        let mime = link.mediaType?.string ?? mimeType(for: href)
        if mime.contains("html") || mime.contains("xhtml"),
           let transformer = htmlTransformer,
           let html = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) {
            data = transformer(href, html).data(using: .utf8) ?? data
        }
        return (data, mime)
    }

    private func serveReadiumCss(name: String) throws -> (Data, String) {
        // ReadiumNavigator is linked statically via SPM, so Bundle(for:EPUBNavigatorViewController.self)
        // resolves to the main app bundle. Resources live in the named sub-bundle instead.
        let bundle = readiumNavigatorBundle()
        guard let url = bundle.url(forResource: name, withExtension: nil,
                                   subdirectory: "Assets/Static/readium-css"),
              let data = try? Data(contentsOf: url) else {
            throw makeError("ReadiumCSS not found: \(name) in \(bundle.bundleIdentifier ?? bundle.bundlePath)", code: 404)
        }
        return (data, "text/css")
    }

    private func readiumNavigatorBundle() -> Bundle {
        if let url = Bundle.main.url(forResource: "Readium_ReadiumNavigator", withExtension: "bundle"),
           let bundle = Bundle(url: url) {
            return bundle
        }
        return Bundle(for: EPUBNavigatorViewController.self)
    }

    private func serveAppFont(name: String) throws -> (Data, String) {
        guard let url = Bundle.main.url(forResource: name, withExtension: nil),
              let data = try? Data(contentsOf: url) else {
            throw makeError("App font not found: \(name)", code: 404)
        }
        let ext = (name as NSString).pathExtension.lowercased()
        return (data, ext == "otf" ? "font/otf" : "font/truetype")
    }

    // MARK: - Helpers

    private func normalizeHref(_ href: String) -> String {
        href.hasPrefix("/") ? String(href.dropFirst()) : href
    }

    private func leafName(_ path: String) -> String {
        let stripped = path.hasPrefix("/") ? String(path.dropFirst()) : path
        return (stripped as NSString).lastPathComponent
    }

    private func mimeType(for href: String) -> String {
        switch (href as NSString).pathExtension.lowercased() {
        case "xhtml": return "application/xhtml+xml"
        case "html", "htm": return "text/html"
        case "css": return "text/css"
        case "js": return "text/javascript"
        case "png": return "image/png"
        case "jpg", "jpeg": return "image/jpeg"
        case "gif": return "image/gif"
        case "svg": return "image/svg+xml"
        case "ttf": return "font/truetype"
        case "otf": return "font/otf"
        case "woff": return "font/woff"
        case "woff2": return "font/woff2"
        default: return "application/octet-stream"
        }
    }

    private func makeError(_ msg: String, code: Int = -1) -> Error {
        NSError(domain: "IosContinuousEpubSchemeHandler", code: code,
                userInfo: [NSLocalizedDescriptionKey: msg])
    }
}

// MARK: - IosContinuousCssInjector

/// Injects ReadiumCSS links and user-preference CSS variables into raw EPUB HTML.
///
/// Mirrors `ContinuousStyleInjector.injectInto` from Android so that iOS Continuous mode renders
/// text with the same theme, font, line-height and margin settings as Android Continuous and the
/// two scroll modes. The CSS framework files themselves are served by [IosContinuousEpubSchemeHandler]
/// from the `Readium_ReadiumNavigator.bundle` that is already embedded in the app.
enum IosContinuousCssInjector {

    private static let cssBase = "\(IosContinuousEpubSchemeHandler.scheme)://readium-css"
    private static let fontBase = "\(IosContinuousEpubSchemeHandler.scheme)://app-fonts"

    // MARK: - HTML injection

    static func injectInto(html: String, href: String, prefs: IosReaderPreferences) -> String {
        var out = html
        let hasAuthorStyles = html.range(of: "<style", options: .caseInsensitive) != nil
            || html.range(of: "<link ", options: .caseInsensitive) != nil

        // 1. Before-CSS (+ default-CSS when no author styles) after <head>.
        // Viewport meta pins layout to device CSS width; without it WKWebView uses its 980px virtual viewport.
        let beforeBlock = """
        \n<meta name="viewport" content="width=device-width, initial-scale=1.0"/>\n\
        <link rel="stylesheet" type="text/css" href="\(cssBase)/ReadiumCSS-before.css"/>\n\
        <style>:root[style],:root{overflow:visible!important;}:root[style]>body,:root>body{overflow:visible!important;}\
        :root{--RS__maxMediaHeight:none;}</style>\n\
        \(hasAuthorStyles ? "" : "<link rel=\"stylesheet\" type=\"text/css\" href=\"\(cssBase)/ReadiumCSS-default.css\"/>\n")
        """
        if let headRange = out.range(of: "<head[^>]*>", options: [.regularExpression, .caseInsensitive], locale: nil) {
            let insertAt = headRange.upperBound
            out.insert(contentsOf: beforeBlock, at: insertAt)
        } else {
            out = beforeBlock + out
        }

        // 2. After-CSS + bundled @font-face + typography overrides + table-fit + image cap before </head>.
        // Typography and TableFit CSS are injected inline (like Android's ContinuousStyleInjector)
        // so they apply before first paint, avoiding FOUC from the WKUserScript path.
        let afterBlock = """
        \n<link rel="stylesheet" type="text/css" href="\(cssBase)/ReadiumCSS-after.css"/>\n\
        <style type="text/css">\n\(bundledFontFaces())\n</style>\n\
        <style type="text/css">\n\(TypographyOverrideKt.TYPOGRAPHY_OVERRIDE_CSS)\n</style>\n\
        <style type="text/css">\n\(TableFit.shared.CSS)\n</style>\n\
        <style type="text/css">img,svg,video{max-width:100%!important;height:auto!important;}</style>\n\
        \(domReadyScript())
        """
        if let headCloseRange = out.range(of: "</head>", options: .caseInsensitive) {
            out.insert(contentsOf: afterBlock, at: headCloseRange.lowerBound)
        } else {
            out += afterBlock
        }

        // 3. --USER__* style attribute on <html>.
        let styleAttr = buildHtmlStyleAttr(prefs: prefs).replacingOccurrences(of: "\"", with: "&quot;")
        if let htmlTagRange = out.range(of: "<html[^>]*", options: [.regularExpression, .caseInsensitive]) {
            let insertAt = htmlTagRange.upperBound
            out.insert(contentsOf: " style=\"\(styleAttr)\"", at: insertAt)
        }
        return out
    }

    // MARK: - Live preference update JS

    // Uses style.setProperty(key, value, 'important') — the three-argument form — because WebKit
    // silently ignores !important when it appears *inside* the value string (either embedded in
    // setAttribute() or as part of the value argument to setProperty()). Passing 'important' as
    // the third argument is the only way that makes WebKit serialize the property into
    // getAttribute('style'), which ReadiumCSS attribute selectors ([style*="--USER__*"]) need to
    // match for live updates to take effect. This matches Readium's own setCSSProperties() in
    // swift-toolkit/Sources/Navigator/EPUB/Scripts/src/utils.js (line: setProperty(key,value,"important")).
    static func buildStyleSetJs(prefs: IosReaderPreferences) -> String {
        var lines: [String] = []
        lines.append("var r=document.documentElement;")

        // Always scrolled in Continuous mode.
        lines.append("r.style.setProperty('--USER__view','readium-scroll-on','important');")

        // Page margins.
        let marginsVal = prefs.pageMargins.truncatingRemainder(dividingBy: 1) == 0
            ? "\(Int(prefs.pageMargins))" : "\(prefs.pageMargins)"
        lines.append("r.style.setProperty('--USER__pageMargins','\(marginsVal)','important');")

        // Appearance — must REMOVE for light to clear a previous dark/sepia setting.
        switch prefs.theme {
        case "dark":
            lines.append("r.style.setProperty('--USER__appearance','readium-night-on','important');")
        case "sepia":
            lines.append("r.style.setProperty('--USER__appearance','readium-sepia-on','important');")
        default:
            lines.append("r.style.removeProperty('--USER__appearance');")
        }

        // DarkDim muted text colour.
        if prefs.textColorArgb != 0 {
            let red = (prefs.textColorArgb >> 16) & 0xFF
            let grn = (prefs.textColorArgb >> 8) & 0xFF
            let blu = prefs.textColorArgb & 0xFF
            let hex = String(format: "#%02X%02X%02X", red, grn, blu)
            lines.append("r.style.setProperty('--USER__textColor','\(hex)','important');")
        } else {
            lines.append("r.style.removeProperty('--USER__textColor');")
        }

        // Font family — must REMOVE both override and family when switching back to publisher font.
        if !prefs.fontFamilyCss.isEmpty {
            let family = prefs.fontFamilyCss
                .replacingOccurrences(of: "\\", with: "\\\\")
                .replacingOccurrences(of: "'", with: "\\'")
            lines.append("r.style.setProperty('--USER__fontOverride','readium-font-on','important');")
            // CSS generic keywords (serif, sans-serif, monospace) must be unquoted.
            // Named families (Literata, Merriweather, OpenDyslexic) need quoted-string form "Name".
            let isGeneric = ["serif", "sans-serif", "monospace", "cursive", "fantasy"]
                .contains(prefs.fontFamilyCss)
            let cssValue = isGeneric ? "'\(family)'" : "'\"' + '\(family)' + '\"'"
            lines.append("r.style.setProperty('--USER__fontFamily',\(cssValue),'important');")
        } else {
            lines.append("r.style.removeProperty('--USER__fontOverride');")
            lines.append("r.style.removeProperty('--USER__fontFamily');")
        }

        // Font size.
        let pct = prefs.fontSizePercent * 100
        let pctStr = pct.truncatingRemainder(dividingBy: 1) == 0
            ? "\(Int(pct))%" : "\(pct)%"
        lines.append("r.style.setProperty('--USER__fontSize','\(pctStr)','important');")

        // Always advanced settings (publisher styles off).
        lines.append("r.style.setProperty('--USER__advancedSettings','readium-advanced-on','important');")

        // Text alignment.
        if prefs.justifyText {
            lines.append("r.style.setProperty('--USER__textAlign','justify','important');")
        } else {
            lines.append("r.style.removeProperty('--USER__textAlign');")
        }

        // Line height.
        if prefs.lineHeightMultiplier > 0 {
            lines.append("r.style.setProperty('--USER__lineHeight','\(prefs.lineHeightMultiplier)','important');")
        } else {
            lines.append("r.style.removeProperty('--USER__lineHeight');")
        }

        return "(function(){\(lines.joined())})()"
    }

    // MARK: - CSS variable builder (used for initial HTML injection only)

    // No !important on custom properties set via an HTML attribute — inline style already wins the
    // cascade, and WebKit's HTML-attribute parser and CSSOM (setAttribute) parser handle !important
    // on custom properties differently, causing silent update failures. So emitImportant is false.
    // Assembly (variable order, scroll-on/advanced-on flags, fontOverride pairing) is the shared
    // ContinuousStyleBuilders.buildUserStyleAttr (epic #1506 / #1510); iOS owns only the
    // WebKit-specific value formatting below.
    static func buildHtmlStyleAttr(prefs: IosReaderPreferences) -> String {
        ContinuousStyleBuilders.shared.buildUserStyleAttr(style: continuousUserStyle(prefs), emitImportant: false)
    }

    /// Maps iOS's [IosReaderPreferences] onto the shared [ContinuousUserStyle] model, keeping iOS's
    /// exact WebKit value formatting (margins/font-size trailing-zero trim, unquoted generic family).
    static func continuousUserStyle(_ prefs: IosReaderPreferences) -> ContinuousUserStyle {
        let marginsVal = prefs.pageMargins.truncatingRemainder(dividingBy: 1) == 0
            ? "\(Int(prefs.pageMargins))" : "\(prefs.pageMargins)"

        let appearance: ContinuousAppearance
        switch prefs.theme {
        case "dark":  appearance = ContinuousAppearance.night
        case "sepia": appearance = ContinuousAppearance.sepia
        default:      appearance = ContinuousAppearance.none
        }

        var textColorHex: String?
        if prefs.textColorArgb != 0 {
            let red = (prefs.textColorArgb >> 16) & 0xFF
            let grn = (prefs.textColorArgb >> 8) & 0xFF
            let blu = prefs.textColorArgb & 0xFF
            textColorHex = String(format: "#%02X%02X%02X", red, grn, blu)
        }

        var fontFamilyCss: String?
        if !prefs.fontFamilyCss.isEmpty {
            // CSS generic keywords stay unquoted; named families get quoted-string form "Name".
            let isGeneric = ["serif", "sans-serif", "monospace", "cursive", "fantasy"]
                .contains(prefs.fontFamilyCss)
            fontFamilyCss = isGeneric ? prefs.fontFamilyCss : "\"\(prefs.fontFamilyCss)\""
        }

        // fontSizePercent is a multiplier (1.0 = 100 %, 1.5 = 150 %).
        let pct = prefs.fontSizePercent * 100
        let pctStr = pct.truncatingRemainder(dividingBy: 1) == 0 ? "\(Int(pct))%" : "\(pct)%"

        let lineHeightCss: String? = prefs.lineHeightMultiplier > 0 ? String(prefs.lineHeightMultiplier) : nil

        return ContinuousUserStyle(
            pageMarginsCss: marginsVal,
            appearance: appearance,
            textColorHex: textColorHex,
            fontFamilyCss: fontFamilyCss,
            fontSizePercentCss: pctStr,
            justify: prefs.justifyText,
            lineHeightCss: lineHeightCss
        )
    }

    // MARK: - Private helpers

    private static func bundledFontFaces() -> String {
        ContinuousStyleBuilders.shared.bundledFontFaces(fontBase: fontBase)
    }

    private static func domReadyScript() -> String {
        // iOS always calls onDomReady at DOMContentLoaded (no all-images-sized gate — WebKit's
        // image-cap CSS keeps layout stable), so gateOnSized is false.
        ContinuousStyleBuilders.shared.domReadyScript(sized: true, gateOnSized: false)
    }
}
