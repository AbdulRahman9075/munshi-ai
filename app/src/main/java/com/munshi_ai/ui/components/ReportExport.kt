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

/**
 * The hook for real export. The Reports page only collects the request; it does not create files.
 * To add export later, implement this interface (write the PDF or Excel file from the same repository data)
 * and pass it to ReportsScreen(exporter = ...). While no exporter is connected the page says so honestly.
 */
fun interface ReportExporter {
    fun export(request: ReportExportRequest)
}
