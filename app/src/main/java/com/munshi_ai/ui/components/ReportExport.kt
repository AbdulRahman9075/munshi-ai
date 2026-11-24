package com.munshi_ai.ui.components

enum class ExportFormat(val label: String) {
    PDF("PDF"),
    EXCEL("Excel"),
}

/** What the user asked to export: the format and the report's date range ('yyyy-MM-dd', inclusive). */
data class ReportExportRequest(
    val format: ExportFormat,
    val fromDate: String,
    val toDate: String,
)

/** Optional override for applications that want to handle Reports page exports themselves. */
fun interface ReportExporter {
    fun export(request: ReportExportRequest)
}
