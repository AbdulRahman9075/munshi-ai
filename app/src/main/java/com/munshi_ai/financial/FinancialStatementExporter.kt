package com.munshi_ai.financial

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private data class Sheet(val name: String, val columns: List<String>, val rows: List<List<Any?>>)

/** Creates one combined PDF or one XLSX workbook containing all three statements and supporting registers. */
object FinancialStatementExporter {

    fun writePdf(output: OutputStream, bundle: FinancialStatementBundle, currencySymbol: String) {
        val sheets = sheets(bundle, currencySymbol)
        val document = PdfDocument()
        val normal = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.rgb(35, 43, 55) }
        val header = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.rgb(35, 43, 55); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f; color = Color.rgb(24, 39, 63); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = Color.rgb(95, 105, 118) }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(215, 221, 229); strokeWidth = 0.7f }
        val headerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(235, 240, 246) }
        val stripeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(248, 250, 252) }
        val pageWidth = 595f
        val pageHeight = 842f
        val left = 38f
        val right = pageWidth - 38f
        val tableWidth = right - left
        val bottom = pageHeight - 44f
        var page: PdfDocument.Page? = null
        var pageNo = 0
        var y = 0f
        var rowIndex = 0

        fun startPage(sheet: Sheet, continued: Boolean) {
            page?.let(document::finishPage)
            pageNo++
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth.toInt(), pageHeight.toInt(), pageNo).create())
            val canvas = page!!.canvas
            canvas.drawText("MUNSHIAI  /  FINANCIAL REPORTS", left, 35f, header)
            canvas.drawText("${bundle.profitLoss.fromDate}  —  ${bundle.profitLoss.toDate}", left, 51f, smallPaint)
            canvas.drawText(sheet.name + if (continued) " (continued)" else "", left, 80f, titlePaint)
            y = 132f
            drawTableHeader(canvas, sheet, left, right, tableWidth, header, headerFill, linePaint, ::columnWidths)
        }
        try {
            for (sheet in sheets) {
                rowIndex = 0
                startPage(sheet, false)
                for (row in sheet.rows) {
                    val canvas = page!!.canvas
                    val widths = columnWidths(sheet, tableWidth)
                    val cells = row.mapIndexed { index, value -> wrapText(displayValue(value), widths[index] - 12f, normal) }
                    val rowHeight = maxOf(24f, (cells.maxOfOrNull { it.size } ?: 1) * 12f + 10f)
                    if (y + rowHeight > bottom) {
                        drawFooter(canvas, pageNo, pageHeight, left, right, linePaint, smallPaint)
                        startPage(sheet, true)
                    }
                    val rowCanvas = page!!.canvas
                    val currentWidths = columnWidths(sheet, tableWidth)
                    val top = y - 17f
                    if (rowIndex % 2 == 1) rowCanvas.drawRect(left, top, right, top + rowHeight, stripeFill)
                    var x = left
                    row.forEachIndexed { column, value ->
                        val width = currentWidths[column]
                        val lines = wrapText(displayValue(value), width - 12f, normal)
                        lines.forEachIndexed { line, text ->
                            val baseline = top + 15f + line * 12f
                            val numeric = value is Number
                            if (numeric) rowCanvas.drawText(text, x + width - 6f - normal.measureText(text), baseline, normal)
                            else rowCanvas.drawText(text, x + 6f, baseline, normal)
                        }
                        x += width
                        if (column < row.lastIndex) rowCanvas.drawLine(x, top, x, top + rowHeight, linePaint)
                    }
                    rowCanvas.drawLine(left, top + rowHeight, right, top + rowHeight, linePaint)
                    y += rowHeight
                    rowIndex++
                }
                drawFooter(page!!.canvas, pageNo, pageHeight, left, right, linePaint, smallPaint)
            }
            page?.let(document::finishPage)
            document.writeTo(output)
        } finally {
            document.close()
        }
    }

    private fun drawTableHeader(
        canvas: Canvas, sheet: Sheet, left: Float, right: Float, width: Float,
        paint: Paint, fill: Paint, line: Paint, widthFor: (Sheet, Float) -> List<Float>,
    ) {
        val widths = widthFor(sheet, width)
        val top = 88f
        val height = 27f
        canvas.drawRect(left, top, right, top + height, fill)
        var x = left
        sheet.columns.forEachIndexed { index, name ->
            val label = wrapText(name, widths[index] - 12f, paint).firstOrNull().orEmpty()
            canvas.drawText(label, x + 6f, top + 18f, paint)
            x += widths[index]
            if (index < sheet.columns.lastIndex) canvas.drawLine(x, top, x, top + height, line)
        }
        canvas.drawLine(left, top + height, right, top + height, line)
    }

    private fun columnWidths(sheet: Sheet, total: Float): List<Float> {
        val ratios = when (sheet.name) {
            "Expenses" -> listOf(.14f, .18f, .34f, .19f, .15f)
            "Assets" -> listOf(.24f, .16f, .14f, .14f, .18f, .14f)
            else -> listOf(.68f, .32f)
        }
        return ratios.map { total * it }
    }

    private fun wrapText(value: String, maxWidth: Float, paint: Paint): List<String> {
        if (value.isEmpty()) return listOf("")
        val result = mutableListOf<String>()
        var line = ""
        value.split(Regex("\\s+")).forEach { word ->
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && paint.measureText(candidate) > maxWidth) {
                result += line
                line = word
            } else line = candidate
            while (paint.measureText(line) > maxWidth && line.length > 1) {
                var split = line.length
                while (split > 1 && paint.measureText(line.substring(0, split)) > maxWidth) split--
                result += line.substring(0, split)
                line = line.substring(split)
            }
        }
        if (line.isNotEmpty()) result += line
        return result.ifEmpty { listOf("") }
    }

    private fun displayValue(value: Any?): String = when (value) {
        is Double, is Float -> String.format(Locale.US, "%,.2f", (value as Number).toDouble())
        is Number -> value.toString()
        else -> value?.toString().orEmpty()
    }

    private fun drawFooter(canvas: Canvas, pageNo: Int, pageHeight: Float, left: Float, right: Float, line: Paint, text: Paint) {
        canvas.drawLine(left, pageHeight - 34f, right, pageHeight - 34f, line)
        val label = "Page $pageNo"
        canvas.drawText(label, right - text.measureText(label), pageHeight - 19f, text)
    }

    fun writeExcel(output: OutputStream, bundle: FinancialStatementBundle, currencySymbol: String) {
        val sheets = sheets(bundle, currencySymbol)
        val zip = ZipOutputStream(output)
        fun add(name: String, body: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(body.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        add("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
              ${sheets.indices.joinToString("") { "<Override PartName=\"/xl/worksheets/sheet${it + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" }}
            </Types>""".trimIndent())
        add("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>""".trimIndent())
        add("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>${sheets.mapIndexed { i, s -> "<sheet name=\"${escapeXml(s.name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("")}</sheets>
            </workbook>""".trimIndent())
        add("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              ${sheets.indices.joinToString("") { "<Relationship Id=\"rId${it + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet${it + 1}.xml\"/>" }}
            </Relationships>""".trimIndent())
        sheets.forEachIndexed { sheetIndex, sheet ->
            val allRows = listOf(sheet.columns) + sheet.rows
            val rowXml = allRows.mapIndexed { rowIndex, row ->
                val cells = row.mapIndexed { columnIndex, value ->
                    val cell = "${columnName(columnIndex + 1)}${rowIndex + 1}"
                    if (value is Number) "<c r=\"$cell\"><v>$value</v></c>"
                    else "<c r=\"$cell\" t=\"inlineStr\"><is><t>${escapeXml(value?.toString() ?: "")}</t></is></c>"
                }.joinToString("")
                "<row r=\"${rowIndex + 1}\">$cells</row>"
            }.joinToString("")
            add("xl/worksheets/sheet${sheetIndex + 1}.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>$rowXml</sheetData></worksheet>""".trimIndent())
        }
        zip.finish()
        zip.flush()
    }

    private fun sheets(bundle: FinancialStatementBundle, symbol: String): List<Sheet> {
        val p = bundle.profitLoss
        val b = bundle.balanceSheet
        val c = bundle.cashFlow
        val amount = "Amount ($symbol)"
        return listOf(
            Sheet("Profit and Loss", listOf("Line item", amount), listOf(
                listOf("Period", "${p.fromDate} to ${p.toDate}"),
                listOf("Net sales", p.netSales), listOf("Cost of goods sold", p.costOfGoodsSold),
                listOf("Gross profit", p.grossProfit), listOf("Operating expenses", p.operatingExpenses),
                listOf("Depreciation", p.depreciation), listOf("Net profit", p.netProfit),
            )),
            Sheet("Balance Sheet", listOf("Line item", amount), listOf(
                listOf("As of", b.asOfDate), listOf("Cash and cash equivalents", b.cash),
                listOf("Customer receivables", b.receivables), listOf("Inventory at current cost", b.inventory),
                listOf("Fixed assets, net", b.fixedAssets), listOf("Total assets", b.totalAssets),
                listOf("Accounts payable", b.accountsPayable), listOf("Customer advances", b.customerAdvances),
                listOf("Bank overdraft", b.bankOverdraft),
                listOf("Total liabilities", b.totalLiabilities), listOf("Owner's equity (balancing amount)", b.ownersEquity),
            )),
            Sheet("Cash Flow", listOf("Line item", amount), listOf(
                listOf("Period", "${c.fromDate} to ${c.toDate}"), listOf("Beginning cash", c.beginningCash),
                listOf("Sales collected", c.salesCollected), listOf("Customer payments", c.customerPayments),
                listOf("Customer refunds", -c.customerRefunds), listOf("Supplier payments", -c.supplierPayments),
                listOf("Operating expenses paid", -c.operatingExpensesPaid),
                listOf("Net operating cash flow", c.operatingCashFlow), listOf("Asset purchases", -c.assetPurchases),
                listOf("Net investing cash flow", c.investingCashFlow),
                listOf("Net change in cash", c.netChange), listOf("Ending cash", c.endingCash),
            )),
            Sheet("Expenses", listOf("Date", "Category", "Description", amount, "Paid from"), bundle.expenses.map {
                listOf(it.date, it.category, it.description, it.amount, it.paymentMethod)
            }),
            Sheet("Assets", listOf("Asset", "Purchase date", "Cost ($symbol)", "Residual ($symbol)", "Useful life (months)", "Paid from"), bundle.assets.map {
                listOf(it.name, it.purchaseDate, it.cost, it.residualValue, it.usefulLifeMonths, it.paymentMethod)
            }),
        )
    }

    private fun columnName(number: Int): String {
        var value = number
        var result = ""
        while (value > 0) {
            val remainder = (value - 1) % 26
            result = "${'A' + remainder}$result"
            value = (value - 1) / 26
        }
        return result
    }

    private fun escapeXml(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}
