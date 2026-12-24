import Foundation
import ReadiumShared
import Riffle

extension Asset {
    func injectingReaderTypographyCss() -> Asset {
        switch self {
        case let .container(containerAsset):
            return .container(ContainerAsset(
                container: containerAsset.container.injectingReaderTypographyCss(),
                format: containerAsset.format
            ))
        case .resource:
            return self
        }
    }
}

extension Container {
    func injectingReaderTypographyCss() -> Container {
        map { href, resource in
            guard TypographyOverrideKt.isReflowableHtmlPath(path: href.path) else {
                return resource
            }
            return TransformingResource(resource) { result in
                result.map { data in
                    // Only touch bytes that round-trip losslessly through UTF-8; non-UTF-8 docs
                    // would be corrupted by re-encoding the replacement-substituted decode.
                    guard let html = String(data: data, encoding: .utf8),
                          html.data(using: .utf8) == data else {
                        return data
                    }
                    let injected = TypographyOverrideKt.injectTypographyOverrideStyleElement(html: html)
                    guard injected != html, let injectedData = injected.data(using: .utf8) else {
                        return data
                    }
                    return injectedData
                }
            }
        }
    }
}
