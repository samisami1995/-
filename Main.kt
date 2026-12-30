package com.gold.signals

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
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
    private lateinit var output: TextView
    private val refresh = object : Runnable {
        override fun run() {
            output.text = prefs(this@MainActivity).getString("report", "لا توجد بيانات بعد")
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val key = EditText(this).apply {
            hint = "مفتاح twelvedata.com"
            setText(prefs(this@MainActivity).getString("key", ""))
        }
        val start = Button(this).apply { text = "تشغيل المراقبة" }
        val stop = Button(this).apply { text = "إيقاف" }
        output = TextView(this).apply { textSize = 16f; setTextIsSelectable(true) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 120, 40, 120)
            listOf(key, start, stop, output).forEach { addView(it) }
        }
        setContentView(ScrollView(this).apply { addView(box) })

        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        start.setOnClickListener {
            prefs(this).edit().putString("key", key.text.toString().trim()).apply()
            startForegroundService(Intent(this, GoldService::class.java))
        }
        stop.setOnClickListener { stopService(Intent(this, GoldService::class.java)) }
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }
}

class Bar(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double)
class Event(val time: Long, val title: String)

class GoldService : Service() {
    @Volatile private var running = false
    private var worker: Thread? = null
    private var lock: PowerManager.WakeLock? = null
    private var lastSignal = 0L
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
                    try { Thread.sleep(300_000 - now % 300_000 + 15_000) } catch (e: InterruptedException) { break }
                }
            }.also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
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

    private fun bars(): List<Bar> {
        val key = prefs(this).getString("key", "")
        val json = JSONObject(fetch("https://api.twelvedata.com/time_series?symbol=XAU/USD&interval=5min&outputsize=5000&timezone=UTC&apikey=$key"))
        val v = json.getJSONArray("values")
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = System.currentTimeMillis()
        return (v.length() - 1 downTo 0).map {
            val o = v.getJSONObject(it)
            Bar(f.parse(o.getString("datetime"))!!.time, o.getDouble("open"), o.getDouble("high"),
                o.getDouble("low"), o.getDouble("close"))
        }.filter { it.time + 300_000 <= now }
    }

    // عناوين أخبار الذهب ومواعيد أخبار الدولار القوية (تحدث كل ساعة)
    private fun updateNews() {
        try {
            val p = Xml.newPullParser()
            p.setInput(fetch("https://news.google.com/rss/search?q=gold+price+XAUUSD+when:1d&hl=en-US&gl=US&ceid=US:en").reader())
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

    private fun trend(closes: List<Double>): Int {
        val p = closes.last()
        val e50 = ema(closes, 50).last()
        val e200 = ema(closes, 200).last()
        return if (p > e200 && e50 > e200) 1 else if (p < e200 && e50 < e200) -1 else 0
    }

    private fun check() {
        val b = bars()
        val now = System.currentTimeMillis()
        val last = b.last()
        if (now - last.time > 1_200_000) { save("السوق مغلق حالياً\nآخر سعر: ${last.close}"); return }
        val hour = now / 3_600_000
        if (hour != newsHour) { updateNews(); newsHour = hour }

        val c = b.map { it.close }
        val fast = ema(c, 9)
        val slow = ema(c, 21)
        val diff = c.indices.map { if (it == 0) 0.0 else c[it] - c[it - 1] }
        val up = ema(diff.map { max(it, 0.0) }, 1.0 / 14).last()
        val down = ema(diff.map { max(-it, 0.0) }, 1.0 / 14).last()
        val rsi = if (up + down == 0.0) 50.0 else 100 * up / (up + down)
        val tr = b.indices.map {
            val prev = if (it == 0) b[0].close else b[it - 1].close
            maxOf(b[it].high - b[it].low, abs(b[it].high - prev), abs(b[it].low - prev))
        }
        val atr = ema(tr, 1.0 / 14).last()

        // الاتجاه من الساعات المغلقة فقط
        val hourly = b.filter { it.time / 3_600_000 < last.time / 3_600_000 }
            .groupBy { it.time / 3_600_000 }.values.map { it.last().close }
        val t = trend(hourly)
        val name = mapOf(1 to "صاعد 📈", -1 to "هابط 📉", 0 to "غير واضح ↔️")

        val soon = events?.filter { it.time > now - 1_800_000 && it.time < now + 86_400_000 } ?: emptyList()
        val danger = soon.any { abs(it.time - now) < 1_800_000 }
        val clock = SimpleDateFormat("HH:mm", Locale.US)
        val calendar = if (events == null) "تعذر جلب المفكرة الاقتصادية"
            else if (soon.isEmpty()) "لا أخبار قوية للدولار خلال 24 ساعة"
            else soon.joinToString("\n") { "⚠️ ${clock.format(Date(it.time))} ${it.title}" }

        val i = c.size - 1
        val buy = fast[i] > slow[i] && fast[i - 1] <= slow[i - 1] && t == 1 && rsi in 50.0..68.0
        val sell = fast[i] < slow[i] && fast[i - 1] >= slow[i - 1] && t == -1 && rsi in 32.0..50.0
        if ((buy || sell) && !danger && last.time != lastSignal) {
            val s = if (buy) 1 else -1
            val text = "الدخول: %.2f\nوقف الخسارة: %.2f\nالهدف: %.2f\nإشارة غير مضمونة"
                .format(Locale.US, last.close, last.close - s * 1.5 * atr, last.close + s * 1.5 * atr)
            alert(2, if (buy) "🟢 شراء ذهب" else "🔴 بيع ذهب", text)
            prefs(this).edit().putString("signal", "${clock.format(Date(now))} ${if (buy) "شراء" else "بيع"}\n$text").apply()
            lastSignal = last.time
        }

        val recent = b.takeLast(12)
        val summary = "السعر: %.2f (%+.2f آخر ساعة)\nأعلى: %.2f | أدنى: %.2f\nاتجاه الساعة: %s\nRSI: %.0f"
            .format(Locale.US, last.close, last.close - recent[0].open,
                recent.maxOf { it.high }, recent.minOf { it.low }, name[t], rsi)
        save("$summary\n\nآخر إشارة:\n${prefs(this).getString("signal", "لا توجد")}\n\nالمفكرة:\n$calendar\n\nالأخبار:\n$news")
        if (hour != lastHour) { alert(3, "📊 ملخص الذهب", "$summary\n$calendar"); lastHour = hour }
    }
}
