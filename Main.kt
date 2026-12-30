package com.gold.signals

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.Color
import java.io.File
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.os.*
import android.util.Xml
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.*
import kotlin.math.abs
import kotlin.math.max

fun prefs(c: Context) = c.getSharedPreferences("gold", Context.MODE_PRIVATE)

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var cards: LinearLayout
    private var shown = ""
    private val gold = Color.parseColor("#F2C14E")
    private val refresh = object : Runnable {
        override fun run() {
            val pr = prefs(this@MainActivity)
            val target = pr.getString("target", null)
            val r = "السعر المباشر (كل 5 ثوانٍ)\n${pr.getString("live", "اضغط تشغيل المراقبة")}" +
                (if (target != null) "\n🔔 تنبيه عند: $target" else "") + "\u0001" +
                pr.getString("report", "حالة التطبيق\nضع المفتاح واضغط تشغيل")
            if (r != shown) { shown = r; draw(r) }
            handler.postDelayed(this, 3000)
        }
    }

    private fun shape(color: String) = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = 36f }
    private fun space() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 28) }
    private fun label(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); setTextIsSelectable(true); setLineSpacing(0f, 1.25f)
        textDirection = View.TEXT_DIRECTION_RTL; layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun draw(report: String) {
        cards.removeAllViews()
        report.split("\u0001").forEachIndexed { index, part ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = shape("#1C2230"); setPadding(40, 32, 40, 32)
            }
            card.addView(label(part.substringBefore("\n"), 18f, gold))
            card.addView(label(part.substringAfter("\n", ""), 16f, Color.WHITE))
            cards.addView(card, space())
            if (index == 0) listOf("summary.png", "chart1.png", "chart5.png").forEach { name ->
                val f = File(filesDir, name)
                if (f.exists()) cards.addView(ImageView(this).apply {
                    setImageBitmap(BitmapFactory.decodeFile(f.path)); adjustViewBounds = true
                }, space())
            }
        }
    }

    private fun button(t: String, color: String, ink: Int) = Button(this).apply {
        text = t; background = shape(color); setTextColor(ink); textSize = 16f
    }

    private fun redraw() { shown = ""; handler.removeCallbacks(refresh); handler.post(refresh) }

    private fun priceAlert() {
        val input = EditText(this).apply {
            hint = "مثال: 3570.50"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        AlertDialog.Builder(this).setTitle("نبهني عند وصول السعر إلى").setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val t = input.text.toString().toDoubleOrNull()
                val now = prefs(this).getString("price", null)?.toDoubleOrNull()
                if (t == null || now == null)
                    Toast.makeText(this, "شغّل المراقبة أولاً واكتب رقماً صحيحاً", Toast.LENGTH_LONG).show()
                else prefs(this).edit().putString("target", t.toString()).putBoolean("above", t > now).apply()
                redraw()
            }
            .setNegativeButton("إلغاء التنبيه") { _, _ -> prefs(this).edit().remove("target").apply(); redraw() }
            .show()
    }

    private fun calibrate() {
        val input = EditText(this).apply {
            hint = "سعر SELL في منصتك الآن"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        AlertDialog.Builder(this).setTitle("معايرة السعر").setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val mine = input.text.toString().toDoubleOrNull()
                val source = prefs(this).getString("source", null)?.toDoubleOrNull()
                if (mine == null || source == null || abs(mine - source) > 50)
                    Toast.makeText(this, "شغّل المراقبة أولاً وتأكد من الرقم", Toast.LENGTH_LONG).show()
                else {
                    prefs(this).edit().putString("calib", (mine - source).toString()).remove("target").apply()
                    startForegroundService(Intent(this, GoldService::class.java).setAction("now"))
                }
                redraw()
            }
            .setNegativeButton("إلغاء المعايرة") { _, _ -> prefs(this).edit().remove("calib").apply(); redraw() }
            .show()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        val key = EditText(this).apply {
            hint = "مفتاح twelvedata.com"
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs(this@MainActivity).getString("key", ""))
        }
        val save = button("", "#2A3142", Color.WHITE)
        fun showKey(edit: Boolean) {
            key.visibility = if (edit) View.VISIBLE else View.GONE
            save.text = if (edit) "💾 حفظ المفتاح" else "✅ المفتاح محفوظ - تعديل"
        }
        showKey(key.text.isEmpty())
        save.setOnClickListener {
            if (key.visibility == View.GONE) showKey(true)
            else if (key.text.isNotBlank()) {
                prefs(this).edit().putString("key", key.text.toString().trim()).apply()
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(key.windowToken, 0)
                key.clearFocus()
                showKey(false)
            }
        }
        val start = button("▶️ تشغيل المراقبة", "#F2C14E", Color.BLACK)
        val now = button("🔄 تحديث فوري", "#2A3142", Color.WHITE)
        val bell = button("🔔 تنبيه السعر", "#2A3142", Color.WHITE)
        val stop = button("⏹ إيقاف", "#2A3142", Color.WHITE)
        val match = button("⚖️ معايرة مع منصتي", "#2A3142", Color.WHITE)
        match.setOnClickListener { calibrate() }
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 80)
            isFocusableInTouchMode = true
            listOf(key, save, start, now, bell, match, stop, cards).forEach { addView(it, space()) }
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0E121B")); addView(box) })
        box.requestFocus()

        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        start.setOnClickListener { startForegroundService(Intent(this, GoldService::class.java)) }
        now.setOnClickListener {
            startForegroundService(Intent(this, GoldService::class.java).setAction("now"))
            Toast.makeText(this, "جاري التحديث", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ redraw() }, 4000)
        }
        bell.setOnClickListener { priceAlert() }
        stop.setOnClickListener { stopService(Intent(this, GoldService::class.java)) }
    }

    override fun onResume() { super.onResume(); shown = ""; handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }
}

class Bar(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double)
class Event(val time: Long, val title: String)

class GoldService : Service() {
    @Volatile private var running = false
    private var worker: Thread? = null
    private var ticker: Thread? = null
    @Volatile private var liveFrame: Frame? = null
    private var manual = 0L
    private val liveBars = java.util.concurrent.ConcurrentSkipListMap<Long, Bar>()
    @Volatile private var offset: Double? = null
    private var raw = listOf<Bar>()
    @Volatile private var rawTime = 0L
    private var lock: PowerManager.WakeLock? = null
    private val lastSignal = mutableMapOf<Int, Long>()
    private var history = listOf<Bar>()
    private var historyHour = 0L
    private var lastHour = 0L
    private var newsHour = 0L
    private var news = "تعذر جلب الأخبار"
    private var events: List<Event>? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "التشغيل", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alert", "الإشارات", NotificationManager.IMPORTANCE_HIGH))
        val n = note("run", "مراقبة الذهب تعمل", "")
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        if (running && i?.action == "now" && System.currentTimeMillis() - manual > 60_000) {
            manual = System.currentTimeMillis()
            rawTime = 0L
            worker?.interrupt()
        }
        if (!running) {
            running = true
            lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gold:watch").apply { acquire() }
            worker = Thread {
                while (running) {
                    try { check() } catch (e: Exception) {
                        save("خطأ: تأكد من المفتاح والإنترنت (${e.javaClass.simpleName})")
                    }
                    val now = System.currentTimeMillis()
                    try { Thread.sleep(60_000 - now % 60_000 + 2_000) } catch (e: InterruptedException) { if (!running) break }
                }
            }.also { it.start() }
            ticker = Thread {
                while (running) {
                    try { tick(JSONObject(fetch("https://api.gold-api.com/price/XAU")).getDouble("price")) }
                    catch (e: Exception) { }
                    try { Thread.sleep(5_000) } catch (e: InterruptedException) { break }
                }
            }.also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        ticker?.interrupt()
        lock?.let { if (it.isHeld) it.release() }
    }

    private fun note(channel: String, title: String, text: String): Notification =
        Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

    private fun alert(id: Int, title: String, text: String) =
        getSystemService(NotificationManager::class.java).notify(id, note("alert", title, text))

    private fun save(text: String) = prefs(this).edit().putString("report", text).apply()

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    private fun bars(tf: Int): List<Bar> {
        val key = prefs(this).getString("key", "")
        val json = JSONObject(fetch("https://api.twelvedata.com/time_series?symbol=XAU/USD&interval=${tf}min&outputsize=5000&timezone=UTC&apikey=$key"))
        val v = json.getJSONArray("values")
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = System.currentTimeMillis()
        return (v.length() - 1 downTo 0).map {
            val o = v.getJSONObject(it)
            Bar(f.parse(o.getString("datetime"))!!.time, o.getDouble("open"), o.getDouble("high"),
                o.getDouble("low"), o.getDouble("close"))
        }.filter { it.time + tf * 60_000L <= now }
    }

    // عناوين أخبار الذهب ومواعيد أخبار الدولار القوية (تحدث كل ساعة)
    private fun updateNews() {
        try {
            val p = Xml.newPullParser()
            p.setInput(fetch("https://news.google.com/rss/search?q=%D8%A3%D8%B3%D8%B9%D8%A7%D8%B1+%D8%A7%D9%84%D8%B0%D9%87%D8%A8+when:1d&hl=ar&gl=AE&ceid=AE:ar").reader())
            val titles = mutableListOf<String>()
            var inItem = false
            while (p.next() != XmlPullParser.END_DOCUMENT && titles.size < 5) {
                if (p.eventType != XmlPullParser.START_TAG) continue
                if (p.name == "item") inItem = true
                else if (inItem && p.name == "title") titles.add("• " + p.nextText())
            }
            news = titles.joinToString("\n")
        } catch (e: Exception) { news = "تعذر جلب الأخبار" }
        try {
            val a = JSONArray(fetch("https://nfs.faireconomy.media/ff_calendar_thisweek.json"))
            events = (0 until a.length()).map { a.getJSONObject(it) }
                .filter { it.optString("country") == "USD" && it.optString("impact") == "High" }
                .map { Event(OffsetDateTime.parse(it.getString("date")).toInstant().toEpochMilli(), it.getString("title")) }
        } catch (e: Exception) { }
    }

    private fun ema(x: List<Double>, a: Double): DoubleArray {
        val r = DoubleArray(x.size)
        r[0] = x[0]
        for (i in 1 until x.size) r[i] = a * x[i] + (1 - a) * r[i - 1]
        return r
    }
    private fun ema(x: List<Double>, n: Int) = ema(x, 2.0 / (n + 1))

    // اتجاه فريم أكبر من الشموع المغلقة فقط
    private fun trends(b: List<Bar>, ms: Long, fastN: Int, slowN: Int): IntArray {
        val keys = mutableListOf<Long>()
        val closes = mutableListOf<Double>()
        b.forEach {
            val k = it.time / ms
            if (keys.isEmpty() || keys.last() != k) { keys.add(k); closes.add(it.close) }
            else closes[closes.lastIndex] = it.close
        }
        val f = ema(closes, fastN)
        val s = ema(closes, slowN)
        var j = 0
        return IntArray(b.size) { i ->
            while (keys[j] != b[i].time / ms) j++
            val p = j - 1
            if (p < 0) 0 else if (closes[p] > s[p] && f[p] > s[p]) 1
            else if (closes[p] < s[p] && f[p] < s[p]) -1 else 0
        }
    }

    class Frame(val b: List<Bar>, val sig: IntArray, val atr: DoubleArray, val rsi: DoubleArray,
                val mid: IntArray, val big: IntArray)

    private fun frame(b: List<Bar>, midMs: Long, bigMs: Long, bigFast: Int, bigSlow: Int): Frame {
        val c = b.map { it.close }
        val fast = ema(c, 9)
        val slow = ema(c, 21)
        val diff = c.indices.map { if (it == 0) 0.0 else c[it] - c[it - 1] }
        val up = ema(diff.map { max(it, 0.0) }, 1.0 / 14)
        val down = ema(diff.map { max(-it, 0.0) }, 1.0 / 14)
        val rsi = DoubleArray(c.size) { if (up[it] + down[it] == 0.0) 50.0 else 100 * up[it] / (up[it] + down[it]) }
        val atr = ema(b.indices.map {
            val p = if (it == 0) b[0].close else b[it - 1].close
            maxOf(b[it].high - b[it].low, abs(b[it].high - p), abs(b[it].low - p))
        }, 1.0 / 14)
        val mid = trends(b, midMs, 20, 50)
        val big = trends(b, bigMs, bigFast, bigSlow)
        val sig = IntArray(c.size) { i ->
            val s = mid[i]
            if (i == 0 || s == 0) 0 else {
                val x = b[i]
                val cross = s * (fast[i] - slow[i]) > 0 && s * (fast[i - 1] - slow[i - 1]) <= 0
                val touch = if (s == 1) x.low <= fast[i] else x.high >= fast[i]
                val bounce = touch && s * (x.close - fast[i]) > 0 && s * (x.close - x.open) > 0 &&
                    s * (fast[i] - slow[i]) > 0
                val r = if (s == 1) rsi[i] else 100 - rsi[i]
                if ((cross || bounce) && r in 45.0..70.0) s * (if (big[i] == s && r <= 65.0) 2 else 1) else 0
            }
        }
        return Frame(b, sig, atr, rsi, mid, big)
    }

    // نسبة تقديرية من صفقات سابقة بنفس النوع، مع خصم سبريد 0.30
    private fun rate(f: Frame, level: Int): String {
        var i = 300
        var n = 0
        var wins = 0
        var net = 0.0
        while (i < f.b.size - 1) {
            if (abs(f.sig[i]) != level) { i++; continue }
            val s = if (f.sig[i] > 0) 1 else -1
            val entry = f.b[i + 1].open
            val d = 1.5 * f.atr[i]
            var j = i + 1
            while (j < f.b.size) {
                val x = f.b[j]
                val lose = if (s == 1) x.low <= entry - d else x.high >= entry + d
                val win = if (s == 1) x.high >= entry + d else x.low <= entry - d
                if (lose || win) { n++; if (!lose) wins++; net += (if (lose) -d else d) - 0.3; break }
                j++
            }
            i = j + 1
        }
        return if (n < 20) "غير معروفة (عينة قليلة: $n)"
        else "${100 * wins / n}% من $n صفقة، الصافي ${String.format(Locale.US, "%+.0f", net)}$"
    }

    private fun chart(f: Frame, s: Int, title: String, chance: String): Bitmap {
        val bmp = Bitmap.createBitmap(1080, 900, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Color.parseColor("#0E121B"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val view = f.b.takeLast(60)
        val a = f.atr.last()
        val entry = view.last().close
        val sl = entry - s * 1.5 * a
        val tp = entry + s * 1.5 * a
        val support = view.minOf { it.low }
        val resist = view.maxOf { it.high }
        val lo = minOf(support, sl, tp) - a * 0.5
        val hi = maxOf(resist, sl, tp) + a * 0.5
        fun y(v: Double) = (130 + (hi - v) / (hi - lo) * 640).toFloat()
        fun text(t: String, x: Float, yy: Float, color: Int, size: Float) {
            p.color = color; p.textSize = size; p.textAlign = Paint.Align.RIGHT
            cv.drawText(t, x, yy, p)
        }
        fun zone(v: Double, half: Double, color: Int, name: String) {
            p.color = color; p.alpha = 60
            cv.drawRect(0f, y(v + half), 1080f, y(v - half), p)
            text("$name ${String.format(Locale.US, "%.2f", v)}", 1060f, y(v) + 10, color, 30f)
        }
        zone(resist, a * 0.3, Color.RED, "المقاومة")
        zone(support, a * 0.3, Color.GREEN, "الدعم")
        if (s != 0) zone(entry, a * 0.2, Color.YELLOW, "منطقة الدخول")
        view.forEachIndexed { i, x ->
            val cx = 20f + i * 13f
            p.color = if (x.close >= x.open) Color.GREEN else Color.RED
            p.strokeWidth = 2f
            cv.drawLine(cx, y(x.high), cx, y(x.low), p)
            cv.drawRect(cx - 4, y(max(x.open, x.close)), cx + 4, y(minOf(x.open, x.close)) + 1, p)
        }
        if (s != 0) listOf(Triple(tp, Color.CYAN, "الهدف"), Triple(sl, Color.MAGENTA, "الوقف")).forEach {
            p.color = it.second; p.strokeWidth = 3f
            cv.drawLine(0f, y(it.first), 1080f, y(it.first), p)
            text("${it.third} ${String.format(Locale.US, "%.2f", it.first)}", 1060f, y(it.first) - 8, it.second, 30f)
        }
        val way = if (s == 1) "صاعد" else "هابط"
        text(title, 1060f, 60f, Color.WHITE, 46f)
        text(if (s == 0) chance else "السبب: اتجاه $way على الفريم الأكبر، وارتداد أو تقاطع المتوسطات", 1060f, 815f, Color.WHITE, 30f)
        text("RSI ${f.rsi.last().toInt()}" + if (s == 0) "" else "  |  نجاح تقديري: $chance", 1060f, 865f, Color.parseColor("#F2C14E"), 30f)
        return bmp
    }

    private fun savePng(name: String, image: Bitmap) {
        val tmp = File(filesDir, "$name.${Thread.currentThread().id}")
        tmp.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tmp.renameTo(File(filesDir, name))
    }

    private fun tick(p: Double) {
        val pr = prefs(this)
        val calib = pr.getString("calib", null)?.toDoubleOrNull()
        val shown = p + (calib ?: 0.0)
        val price = String.format(Locale.US, "%.2f", shown)
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        pr.edit().putString("source", p.toString()).putString("price", shown.toString()).putString("live", "$price  ($time)").apply()
        val target = pr.getString("target", null)?.toDoubleOrNull()
        if (target != null && (if (pr.getBoolean("above", true)) shown >= target else shown <= target)) {
            alert(5, "🔔 وصل السعر", "الذهب $price (هدف التنبيه $target)")
            pr.edit().remove("target").apply()
        }
        val minute = System.currentTimeMillis() / 60_000 * 60_000
        val old = liveBars[minute]
        liveBars[minute] = if (old == null) Bar(minute, p, p, p, p)
            else Bar(minute, old.open, max(old.high, p), minOf(old.low, p), p)
        while (liveBars.size > 600) liveBars.pollFirstEntry()
        val f = liveFrame ?: return
        val x = f.b.last()
        val v = p + (calib ?: offset ?: 0.0)
        val start = System.currentTimeMillis() / 300_000 * 300_000
        val bars = if (start > x.time) f.b + Bar(start, v, v, v, v)
            else f.b.dropLast(1) + Bar(x.time, x.open, max(x.high, v), minOf(x.low, v), v)
        savePng("summary.png", chart(Frame(bars, f.sig, f.atr, f.rsi, f.mid, f.big), 0,
            "الذهب $price - مباشر 5 د", "آخر تحديث $time"))
    }

    private fun check() {
        val now = System.currentTimeMillis()
        // نجلب من المزود كل دقيقتين فقط، وبينها نبني الشمعة من السعر المباشر
        if (raw.isEmpty() || now - rawTime >= 110_000) {
            raw = bars(1)
            rawTime = now
            liveBars[raw.last().time]?.let { offset = raw.last().close - it.close }
        }
        val last = raw.last()
        if (now - last.time > 600_000) { liveFrame = null; save("حالة السوق\nمغلق حالياً\nآخر سعر: ${last.close}"); return }
        val shift = offset
        val m1 = if (shift == null) raw else raw + liveBars.tailMap(last.time, false).values
            .filter { it.time + 60_000 <= now }
            .map { Bar(it.time, it.open + shift, it.high + shift, it.low + shift, it.close + shift) }
        val hour = now / 3_600_000
        if (hour != historyHour) { history = bars(5); historyHour = hour }
        if (hour != newsHour) { updateNews(); newsHour = hour }

        // نكمل شموع 5 دقائق من شموع الدقيقة
        val extra = m1.groupBy { it.time / 300_000 }
            .filter { (k, _) -> k * 300_000 > history.last().time && (k + 1) * 300_000 <= now }
            .map { (k, v) -> Bar(k * 300_000, v[0].open, v.maxOf { it.high }, v.minOf { it.low }, v.last().close) }
        val calib = prefs(this).getString("calib", null)?.toDoubleOrNull()
        val adj = if (calib == null) 0.0 else calib - (offset ?: 0.0)
        fun moved(x: List<Bar>) = x.map { Bar(it.time, it.open + adj, it.high + adj, it.low + adj, it.close + adj) }
        val f5 = frame(moved(history + extra), 900_000, 3_600_000, 50, 200)
        val f1 = frame(moved(m1), 300_000, 900_000, 20, 50)
        liveFrame = f5

        val soon = events?.filter { it.time > now - 1_800_000 && it.time < now + 86_400_000 } ?: emptyList()
        val danger = soon.any { abs(it.time - now) < 1_800_000 }
        val clock = SimpleDateFormat("HH:mm", Locale.US)
        fun n(x: Double) = String.format(Locale.US, "%.2f", x)

        listOf(1 to f1, 5 to f5).forEach { (tf, f) ->
            val i = f.sig.lastIndex
            val k = if (f.sig[i] != 0) i else if (tf == 1) i - 1 else i
            val v = f.sig[k]
            val t = f.b[k].time
            val wait = if (tf == 1) 600_000 else 1_800_000
            if (v != 0 && !danger && t - (lastSignal[tf] ?: 0L) >= wait) {
                val s = if (v > 0) 1 else -1
                val price = f.b.last().close
                val title = (if (s == 1) "🟢 شراء" else "🔴 بيع") +
                    (if (abs(v) == 2) " قوية" else " سريعة") + " - فريم $tf د"
                val chance = rate(f, abs(v))
                val text = "الدخول: ${n(price)}\nالوقف: ${n(price - s * 1.5 * f.atr.last())}\nالهدف: ${n(price + s * 1.5 * f.atr.last())}\nنجاح تقديري: $chance"
                val image = chart(f, s, title, chance)
                savePng("chart$tf.png", image)
                getSystemService(NotificationManager::class.java).notify(if (tf == 1) 4 else 2,
                    Notification.Builder(this, "alert").setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title).setContentText(text.replace("\n", " | "))
                        .setStyle(Notification.BigPictureStyle().bigPicture(image)).build())
                prefs(this).edit().putString("signal$tf", "$title (${clock.format(Date(now))})\n$text").apply()
                lastSignal[tf] = t
            }
        }

        val recent = f5.b.takeLast(60)
        val name = mapOf(1 to "صاعد 📈", -1 to "هابط 📉", 0 to "متذبذب ↔️")
        val analysis = "فريم 5 د: ${name[f1.mid.last()]}\nفريم 15 د: ${name[f5.mid.last()]}\nفريم الساعة: ${name[f5.big.last()]}\nالدعم: ${n(recent.minOf { it.low })}\nالمقاومة: ${n(recent.maxOf { it.high })}" +
            if (danger) "\n⚠️ خبر قوي قريب، لا تدخل الآن" else ""
        val calendar = if (events == null) "تعذر جلبها" else if (soon.isEmpty()) "لا أخبار قوية خلال 24 ساعة"
            else soon.joinToString("\n") { "⚠️ ${clock.format(Date(it.time))} ${it.title}" }
        val way = "5 د: ${name[f1.mid.last()]}  |  15 د: ${name[f5.mid.last()]}  |  الساعة: ${name[f5.big.last()]}"
        val overview = chart(f5, 0, "ملخص الذهب ${n(m1.last().close  + adj)} - شارت 5 دقائق", way)
        savePng("summary.png", overview)
        save(listOf(
            "سعر الذهب\n${n(m1.last().close  + adj)}",
            "إشارة الدقيقة\n${prefs(this).getString("signal1", "لا توجد بعد")}",
            "إشارة 5 دقائق\n${prefs(this).getString("signal5", "لا توجد بعد")}",
            "التحليل\n$analysis",
            "أخبار أمريكية مهمة\n$calendar",
            "أخبار الذهب\n$news"
        ).joinToString("\u0001"))
        if (hour != lastHour) {
            getSystemService(NotificationManager::class.java).notify(3,
                Notification.Builder(this, "alert").setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("📊 ذهب ${n(m1.last().close  + adj)}").setContentText(analysis.replace("\n", " | "))
                    .setStyle(Notification.BigPictureStyle().bigPicture(overview)).build())
            lastHour = hour
        }
    }
}
