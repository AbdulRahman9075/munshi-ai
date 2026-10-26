package com.munshi_ai.ui.screens

//import java.time.LocalDate
//import java.time.format.DateTimeFormatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.munshi_ai.data.repository.DailySales
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.TransactionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val DashboardInk = Color(0xFF172B4D)
private val DashboardMuted = Color(0xFF738198)
private val DashboardGreen = Color(0xFF16856B)
private val DashboardGreenSoft = Color(0xFFE7F5F0)
private val DashboardBlue = Color(0xFF4263EB)
private val DashboardBlueSoft = Color(0xFFEEF1FF)
private val DashboardOrange = Color(0xFFD97706)
private val DashboardOrangeSoft = Color(0xFFFFF3E0)
private val DashboardBorder = Color(0xFFE6EBF2)
private val DashboardBackground = Color(0xFFF5F7FB)

private data class HomeData(
    val shopName: String,
    val symbol: String,
    val sales: Double,
    val transactionCount: Long,
    val outstanding: Double,
    val lowStock: Long,
    val activeProducts: Long,
    val weeklySales: List<DailySales>,
    val recent: List<com.munshi_ai.data.repository.TransactionHeader>,
)

private fun loadHome(repo: MunshiRepository): HomeData {
    val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val dayFormat = SimpleDateFormat("EEE", Locale.ENGLISH)

    // Get today's date using APIs compatible with minSdk 24.
    val today = Calendar.getInstance()

    // Calculate the date range for the last seven days.
    val end = dateFormat.format(today.time)

    val startCalendar = today.clone() as Calendar
    startCalendar.add(Calendar.DAY_OF_YEAR, -6)
    val start = dateFormat.format(startCalendar.time)

    val dashboard = repo.reports.dashboard()

    // Fetch sales records for the last seven days.
    val byDay = repo.reports.dailySales(start, end).associateBy { it.day }

    val week = (0..6).map { offset ->
        val dayCalendar = today.clone() as Calendar

        // Generate dates from six days ago through today.
        dayCalendar.add(Calendar.DAY_OF_YEAR, offset - 6)

        val key = dateFormat.format(dayCalendar.time)
        val existing = byDay[key]

        DailySales(
            day = dayFormat.format(dayCalendar.time),
            transactionCount = existing?.transactionCount ?: 0L,
            totalSales = existing?.totalSales ?: 0.0,
            cashCollected = existing?.cashCollected ?: 0.0,
            creditGiven = existing?.creditGiven ?: 0.0,
        )
    }

    return HomeData(
        shopName = repo.settings.getShopName().ifBlank { "MunshiAI" },
        symbol = repo.settings.getCurrency().symbol,
        sales = dashboard.today.totalSales,
        transactionCount = dashboard.today.transactionCount,
        outstanding = dashboard.totalOutstanding,
        lowStock = dashboard.lowStockCount,
        activeProducts = dashboard.activeProducts,
        weeklySales = week,
        recent = repo.sales.listTransactions(
            TransactionFilter(type = "SALE", limit = 8)
        ),
    )
}
@Composable
fun HomeScreen(repo: MunshiRepository, onNavigate: (String) -> Unit) {
    var data by remember { mutableStateOf<HomeData?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(refreshKey) {
        isLoading = true
        error = ""
        try {
            data = withContext(Dispatchers.IO) { loadHome(repo) }
        } catch (e: Exception) {
            error = e.message ?: "Unable to load dashboard data."
        } finally {
            isLoading = false
        }
    }

    val current = data
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(DashboardBackground),
        contentPadding = PaddingValues(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("YOUR BUSINESS", color = DashboardMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                    Spacer(Modifier.height(5.dp))
                    Text(current?.shopName ?: "MunshiAI", color = DashboardInk, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Here’s your shop at a glance", color = DashboardMuted, fontSize = 13.sp)
                }
                Surface(
                    modifier = Modifier.size(46.dp),
                    shape = CircleShape,
                    color = DashboardGreenSoft,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("M", color = DashboardGreen, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }

        if (isLoading && current == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = DashboardGreen)
                }
            }
        }

        if (error.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Dashboard could not load", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                        Text(error, color = DashboardMuted, fontSize = 12.sp)
                        TextButton(onClick = { refreshKey++ }) { Text("Try again") }
                    }
                }
            }
        }

        if (current != null) {
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = DashboardInk),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(Color(0xFF5FE0B5), CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text("TODAY'S SALES", color = Color(0xFFCBD6E6), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { refreshKey++ }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                                Text("Refresh")
                            }
                        }
                        Text(money(current.symbol, current.sales), color = Color.White, fontSize = 31.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(5.dp))
                        Text("${current.transactionCount} completed sale(s) today", color = Color(0xFFCBD6E6), fontSize = 12.sp)
                        Spacer(Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onNavigate("POS") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = DashboardGreen),
                            ) { Text("+ New sale", fontWeight = FontWeight.SemiBold) }
                            OutlinedButton(
                                onClick = { onNavigate("Inventory") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            ) { Text("Inventory") }
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Outstanding credit",
                        value = money(current.symbol, current.outstanding),
                        caption = "Customers owe",
                        symbol = "↗",
                        iconBg = DashboardBlueSoft,
                        iconColor = DashboardBlue,
                    )
                    MetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Low-stock items",
                        value = current.lowStock.toString(),
                        caption = "Need attention",
                        symbol = "!",
                        iconBg = DashboardOrangeSoft,
                        iconColor = DashboardOrange,
                    )
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(0.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Sales overview", color = DashboardInk, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text("Last 7 days", color = DashboardMuted, fontSize = 12.sp)
                            }
                            Text(
                                money(current.symbol, current.weeklySales.sumOf { it.totalSales }),
                                color = DashboardGreen,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        SalesChart(current.weeklySales)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            current.weeklySales.forEach {
                                Text(it.day, color = DashboardMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Recent transactions", color = DashboardInk, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("Latest completed sales", color = DashboardMuted, fontSize = 12.sp)
                    }
                    TextButton(onClick = { refreshKey++ }) { Text("Refresh") }
                }
            }

            if (current.recent.isEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 25.dp, horizontal = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("▤", color = DashboardMuted, fontSize = 28.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("No transactions yet", color = DashboardInk, fontWeight = FontWeight.SemiBold)
                            Text("Your sales history will appear here.", color = DashboardMuted, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                items(current.recent, key = { it.id }) { transaction ->
                    TransactionCard(
                        receipt = transaction.receiptNo ?: "Sale #${transaction.id}",
                        customer = transaction.customerName?.takeIf { it.isNotBlank() } ?: "Walk-in customer",
                        time = transaction.timestamp,
                        amount = money(current.symbol, transaction.totalAmount),
                        paymentStatus = transaction.paymentStatus,
                    )
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallSummary("Active products", current.activeProducts.toString(), Modifier.weight(1f))
                    SmallSummary("Sales this week", current.weeklySales.sumOf { it.transactionCount }.toString(), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier,
    title: String,
    value: String,
    caption: String,
    symbol: String,
    iconBg: Color,
    iconColor: Color,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Box(Modifier.size(32.dp).background(iconBg, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Text(symbol, color = iconColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text(value, color = DashboardInk, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(title, color = DashboardInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(caption, color = DashboardMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun SmallSummary(title: String, value: String, modifier: Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = DashboardMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(value, color = DashboardInk, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun TransactionCard(
    receipt: String,
    customer: String,
    time: String,
    amount: String,
    paymentStatus: String,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).background(DashboardGreenSoft, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Text("↙", color = DashboardGreen, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(customer, color = DashboardInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text("$receipt · ${time.take(16)}", color = DashboardMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(amount, color = DashboardInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                val statusColor = if (paymentStatus == "PAID") DashboardGreen else DashboardOrange
                Text(paymentStatus.lowercase().replaceFirstChar { it.uppercase() }, color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SalesChart(points: List<DailySales>) {
    Canvas(Modifier.fillMaxWidth().height(132.dp)) {
        if (points.isEmpty()) return@Canvas
        val values = points.map { it.totalSales.coerceAtLeast(0.0).toFloat() }
        val maxValue = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val left = 5f
        val right = size.width - 5f
        val top = 8f
        val bottom = size.height - 8f
        val chartHeight = bottom - top
        val chartWidth = right - left

        for (i in 0..3) {
            val y = top + chartHeight * i / 3f
            drawLine(DashboardBorder, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
        }

        val coords = values.mapIndexed { index, value ->
            val x = if (values.size == 1) left + chartWidth / 2f
            else left + chartWidth * index / (values.size - 1).toFloat()
            val y = bottom - (value / maxValue) * chartHeight
            Offset(x, y)
        }
        val area = Path().apply {
            moveTo(coords.first().x, bottom)
            coords.forEach { lineTo(it.x, it.y) }
            lineTo(coords.last().x, bottom)
            close()
        }
        drawPath(area, DashboardGreenSoft)
        val line = Path().apply {
            moveTo(coords.first().x, coords.first().y)
            coords.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(line, DashboardGreen, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        coords.forEach { point ->
            drawCircle(Color.White, radius = 5.dp.toPx(), center = point)
            drawCircle(DashboardGreen, radius = 3.dp.toPx(), center = point)
        }
    }
}

private fun money(symbol: String, amount: Double): String =
    "$symbol ${String.format(Locale.US, "%,.2f", amount)}"
