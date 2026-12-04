package com.example.ocr

object CodeExtractor {
    private val CODE_REGEX = Regex("(?<![A-Z0-9a-z])[A-Z0-9]{12}(?![A-Z0-9a-z])")

    /**
     * Extracts unique 12-character uppercase alphanumeric codes ([A-Z0-9]{12})
     * in reading order from OCR text output.
     */
    fun extractTwelveCharCodes(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val results = LinkedHashSet<String>()
        for (match in CODE_REGEX.findAll(rawText)) {
            results.add(match.value)
        }
        return results.toList()
    }
}
