package com.example.minvest

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.DriverManager
import java.util.Locale

// ---------------------------------------------------------------------------
//  НАСТРОЙКИ ПОДКЛЮЧЕНИЯ
// ---------------------------------------------------------------------------
data class DbConfig(
    val type: String = "MS SQL Server",
    val server: String = "",      // 192.168.1.10  |  192.168.1.10:1433  |  192.168.1.10\SQLEXPRESS
    val user: String = "",
    val password: String = "",
    val database: String = "",
    val objectId: Int = 1,        // ID склада/объекта (Objects.ID) для прихода
    val operatorId: Int = 1,      // ID оператора (Users.ID)
    val partnerId: Int = 0,       // ID поставщика (0 = не указан)
)

class ConfigStore(ctx: Context) {
    private val p = ctx.getSharedPreferences("db", Context.MODE_PRIVATE)
    fun load() = DbConfig(
        type = p.getString("type", "MS SQL Server")!!,
        server = p.getString("server", "")!!,
        user = p.getString("user", "")!!,
        password = p.getString("password", "")!!,
        database = p.getString("database", "")!!,
        objectId = p.getInt("objectId", 1),
        operatorId = p.getInt("operatorId", 1),
        partnerId = p.getInt("partnerId", 0),
    )

    fun save(c: DbConfig) = p.edit()
        .putString("type", c.type).putString("server", c.server)
        .putString("user", c.user).putString("password", c.password)
        .putString("database", c.database)
        .putInt("objectId", c.objectId).putInt("operatorId", c.operatorId)
        .putInt("partnerId", c.partnerId).apply()
}

// ---------------------------------------------------------------------------
//  СХЕМА БАЗЫ MICROINVEST. ЭТО ПРЕДПОЛОЖЕНИЯ - СВЕРЬТЕ ЧЕРЕЗ ЭКРАН «СТРУКТУРА БД»
//  Если имена таблиц/колонок у вас другие, правятся только строки ниже.
// ---------------------------------------------------------------------------
object Schema {
    /** Поиск: точный штрихкод/код ИЛИ часть названия. Параметры: 1-4 = текст, 5 = %название%. */
    val SEARCH_SQL = """
        SELECT TOP 50
            g.ID AS ID, g.Code AS Code, g.BarCode1 AS BarCode, g.Name AS Name,
            g.Measure1 AS Measure, g.PriceIn AS PriceIn, g.PriceOut1 AS PriceOut,
            ISNULL((SELECT SUM(o.Qtty * o.Sign) FROM Operations o WHERE o.GoodID = g.ID), 0) AS Stock
        FROM Goods g
        WHERE ISNULL(g.Deleted, 0) = 0
          AND (g.BarCode1 = ? OR g.BarCode2 = ? OR g.BarCode3 = ? OR g.Code = ?
               OR g.Name LIKE ?)
        ORDER BY g.Name
    """.trimIndent()

    const val OPER_TYPE_PURCHASE = 1   // тип операции «Приход» (ПРОВЕРИТЬ)

    val NEXT_DOC_SQL = "SELECT ISNULL(MAX(Acct),0)+1 FROM Operations WHERE OperType = $OPER_TYPE_PURCHASE"

    /** Параметры: OperType, Acct, GoodID, PartnerID, ObjectID, OperatorID, Qtty, PriceIn, PriceOut */
    val INSERT_OPERATION = """
        INSERT INTO Operations
            (OperType, Acct, GoodID, PartnerID, ObjectID, OperatorID, Qtty, Sign, PriceIn, PriceOut, [Date])
        VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, GETDATE())
    """.trimIndent()

    val UPDATE_PRICES = "UPDATE Goods SET PriceIn = ?, PriceOut1 = ? WHERE ID = ?"

    val INSPECT_TABLES = listOf(
        "Store", "Lots", "NextAcct", "Documents", "OperationType", "Registration", "PriceRules", "Payments",
    )
}

// ---------------------------------------------------------------------------
data class Product(
    val id: Int, val code: String?, val barcode: String?, val name: String,
    val measure: String?, val priceIn: Double, val priceOut: Double, val stock: Double,
)

data class ReceiptLine(val product: Product, val qty: Double, val priceIn: Double, val priceOut: Double)

suspend fun <T> io(block: () -> T): Result<T> = withContext(Dispatchers.IO) { runCatching(block) }

fun String?.num(): Double? = this?.trim()?.replace(',', '.')?.toDoubleOrNull()
fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }

class Repo(private val cfg: DbConfig) {

    private fun open(): Connection {
        Class.forName("net.sourceforge.jtds.jdbc.Driver")
        DriverManager.setLoginTimeout(8)
        val s = cfg.server.trim()
        val inst = if (s.contains('\\')) s.substringAfter('\\') else null
        val hostPort = s.substringBefore('\\')
        val host = hostPort.substringBefore(':')
        val port = if (hostPort.contains(':')) hostPort.substringAfter(':') else null
        val sb = StringBuilder("jdbc:jtds:sqlserver://").append(host)
        if (port != null && inst == null) sb.append(':').append(port)
        sb.append('/').append(cfg.database.trim())
        if (inst != null) sb.append(";instance=").append(inst)
        sb.append(";loginTimeout=8;socketTimeout=30")
        return DriverManager.getConnection(sb.toString(), cfg.user, cfg.password)
    }

    fun test(): String = open().use { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT @@VERSION").use { r ->
                r.next(); r.getString(1).lineSequence().first()
            }
        }
    }

    fun search(q: String): List<Product> = open().use { c ->
        val t = q.trim()
        val like = "%" + t.replace(Regex("\\s+"), "%") + "%"
        c.prepareStatement(Schema.SEARCH_SQL).use { ps ->
            for (i in 1..4) ps.setString(i, t)
            ps.setString(5, like)
            ps.executeQuery().use { r ->
                val out = mutableListOf<Product>()
                while (r.next()) out += Product(
                    id = r.getInt("ID"), code = r.getString("Code"), barcode = r.getString("BarCode"),
                    name = r.getString("Name") ?: "", measure = r.getString("Measure"),
                    priceIn = r.getDouble("PriceIn"), priceOut = r.getDouble("PriceOut"),
                    stock = r.getDouble("Stock"),
                )
                out
            }
        }
    }

    /** Выводит список таблиц и колонок ключевых таблиц - чтобы сверить схему. */
    fun inspect(): String = open().use { c ->
        val sb = StringBuilder("== Таблицы ==\n")
        c.createStatement().use { st ->
            st.executeQuery("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME").use { r ->
                val names = mutableListOf<String>()
                while (r.next()) names += r.getString(1)
                sb.appendLine(names.joinToString(", "))
            }
        }
        sb.appendLine().appendLine("== Колонки ==")
        val inList = Schema.INSPECT_TABLES.joinToString(",") { "'$it'" }
        c.createStatement().use { st ->
            st.executeQuery(
                "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS " +
                    "WHERE TABLE_NAME IN ($inList) ORDER BY TABLE_NAME, ORDINAL_POSITION"
            ).use { r ->
                var last = ""
                while (r.next()) {
                    val t = r.getString(1)
                    if (t != last) { sb.appendLine().appendLine("[$t]"); last = t }
                    sb.appendLine("  ${r.getString(2)}  ${r.getString(3)}  null=${r.getString(4)}")
                }
            }
        }
        sb.appendLine().appendLine("== Примеры данных ==")
        for (q in listOf("SELECT * FROM OperationType", "SELECT * FROM NextAcct", "SELECT TOP 3 * FROM Store", "SELECT TOP 3 * FROM Lots")) {
            sb.appendLine().appendLine(q)
            try {
                c.createStatement().use { st ->
                    st.executeQuery(q).use { r ->
                        val md = r.metaData
                        val n = md.columnCount
                        sb.appendLine((1..n).joinToString(" | ") { md.getColumnName(it) })
                        while (r.next()) sb.appendLine((1..n).joinToString(" | ") { (r.getString(it) ?: "NULL") })
                    }
                }
            } catch (e: Exception) { sb.appendLine("ошибка: ${e.message}") }
        }
        sb.toString()
    }

    /** Приход. dryRun = true - в базу ничего не пишем, только показываем, что было бы записано. */
    fun postReceipt(lines: List<ReceiptLine>, dryRun: Boolean): String {
        if (dryRun) {
            return "ПРОБНЫЙ РЕЖИМ - в базу ничего не записано.\n" + lines.joinToString("\n") {
                "• ${it.product.name}: ${fmt(it.qty)} шт, закуп ${fmt(it.priceIn)}, продажа ${fmt(it.priceOut)}"
            }
        }
        open().use { c ->
            c.autoCommit = false
            try {
                val acct = c.createStatement().use { st ->
                    st.executeQuery(Schema.NEXT_DOC_SQL).use { r -> r.next(); r.getLong(1) }
                }
                c.prepareStatement(Schema.INSERT_OPERATION).use { ps ->
                    for (l in lines) {
                        ps.setInt(1, Schema.OPER_TYPE_PURCHASE)
                        ps.setLong(2, acct)
                        ps.setInt(3, l.product.id)
                        ps.setInt(4, cfg.partnerId)
                        ps.setInt(5, cfg.objectId)
                        ps.setInt(6, cfg.operatorId)
                        ps.setDouble(7, l.qty)
                        ps.setDouble(8, l.priceIn)
                        ps.setDouble(9, l.priceOut)
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
                c.prepareStatement(Schema.UPDATE_PRICES).use { ps ->
                    for (l in lines) {
                        ps.setDouble(1, l.priceIn); ps.setDouble(2, l.priceOut); ps.setInt(3, l.product.id)
                        ps.addBatch()
                    }
                    ps.executeBatch()
                }
                c.commit()
                return "Приход №$acct записан (${lines.size} поз.)."
            } catch (e: Exception) {
                c.rollback(); throw e
            }
        }
    }
}
