package com.riffle.core.catalog.kavita

import kotlinx.serialization.json.Json

internal val KavitaJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    coerceInputValues = true
}
