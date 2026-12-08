package com.example.lagdetektor

import android.app.Activity
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {

    private class Issue(val lvl: Int, val title: String, val why: String, val fix: String)

    private lateinit var out: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 60)
        }
        root.addView(TextView(this).apply {
            text = "Detektor Lag Hp Samsung"; textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = "Tip: main game sampai lag, lalu SEGERA buka aplikasi ini. Suhu dan beban masih terbaca saat hp sedang panas."
            textSize = 13f; setPadding(0, 10, 0, 20)
        })
        root.addView(Button(this).apply {
            text = "Analisis sekarang"; setOnClickListener { scan() }
        })
        root.addView(Button(this).apply {
            text = "Izinkan Usage Access (lihat aplikasi boros)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        })
        out = TextView(this).apply { textSize = 15f; setTextIsSelectable(true); setPadding(0, 24, 0, 0) }
        root.addView(out)
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })
    }

    override fun onResume() { super.onResume(); scan() }

    private fun hasUsageAccess(): Boolean {
        val ao = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        return ao.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    private fun cpuCapRatio(): Float? {
        var cap = 0L; var max = 0L
        for (i in 0 until Runtime.getRuntime().availableProcessors()) {
            try {
                val d = "/sys/devices/system/cpu/cpu$i/cpufreq/"
                cap += File(d + "scaling_max_freq").readText().trim().toLong()
                max += File(d + "cpuinfo_max_freq").readText().trim().toLong()
            } catch (e: Exception) { }
        }
        return if (max > 0) cap.toFloat() / max else null
    }

    private fun scan() {
        val issues = mutableListOf<Issue>()
        val sb = StringBuilder()

        val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val lv = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val sc = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (sc > 0) lv * 100 / sc else -1
        val plugged = (bi?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val saver = pm.isPowerSaveMode
        val thermal = pm.currentThermalStatus
        val thermalName = listOf("Normal", "Ringan", "Sedang", "Berat", "Kritis", "Darurat", "Mati")
            .getOrElse(thermal) { "?" }

        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        val totGb = mi.totalMem / 1e9
        val freePct = (mi.availMem * 100 / mi.totalMem).toInt()

        val sf = StatFs(Environment.getDataDirectory().path)
        val stFree = (sf.availableBytes * 100 / sf.totalBytes).toInt()

        val cap = cpuCapRatio()

        sb.append("== DATA HP ==\n")
        sb.append("Suhu baterai: %.1f °C\nStatus thermal: %s\n".format(temp, thermalName))
        sb.append("Baterai: $pct%" + (if (plugged) " (charging)" else "") + " | Hemat daya: " + (if (saver) "AKTIF" else "mati") + "\n")
        sb.append("RAM: %.1f GB total, %d%% kosong\n".format(totGb, freePct))
        sb.append("Penyimpanan kosong: $stFree%\n")
        sb.append("Batas CPU: " + (if (cap != null) "${(cap * 100).toInt()}% dari maksimum" else "tidak terbaca di hp ini") + "\n")

        if (thermal >= 3) issues.add(Issue(3, "Overheat berat (sistem menurunkan performa)",
            "Status thermal Android: $thermalName. Sistem sengaja memperlambat CPU/GPU agar hp tidak terlalu panas.",
            "Lepas casing, jangan main sambil charging, istirahat 10 menit, turunkan grafis dan batas FPS game."))
        else if (thermal == 2 || temp >= 42f) issues.add(Issue(3, "Hp terlalu panas",
            "Suhu %.1f °C, status $thermalName. Throttling hampir pasti terjadi saat main lama.".format(temp),
            "Main di ruangan sejuk, lepas casing, kurangi grafis. Di Samsung: Game Launcher > Game Booster > atur pengelola performa ke Hemat/Seimbang."))
        else if (thermal == 1 || temp >= 38f) issues.add(Issue(2, "Hp mulai hangat",
            "Suhu %.1f °C. Belum throttling berat tetapi mendekati batas.".format(temp),
            "Hindari charging sambil main dan turunkan pengaturan grafis."))

        if (cap != null && cap < 0.7f) issues.add(Issue(3, "Kecepatan CPU dibatasi sistem",
            "Batas frekuensi CPU hanya ${(cap * 100).toInt()}% dari maksimum. Biasanya akibat mode hemat daya atau panas.",
            "Matikan mode hemat daya dan dinginkan hp."))

        if (saver) issues.add(Issue(3, "Mode hemat daya aktif",
            "Mode ini membatasi CPU dan GPU secara sengaja.",
            "Pengaturan > Baterai > matikan Mode hemat daya."))

        if (freePct < 15 || mi.lowMemory) issues.add(Issue(3, "RAM hampir penuh",
            "Hanya $freePct% RAM kosong. Game akan tersendat dan aplikasi lain ditutup ulang terus.",
            "Tutup aplikasi latar. Di Samsung: Perawatan perangkat > Memori > Bersihkan sekarang."))
        else if (freePct < 25) issues.add(Issue(2, "RAM mulai sempit",
            "$freePct% RAM kosong.", "Tutup aplikasi yang tidak dipakai sebelum main."))
        if (totGb < 4.5) issues.add(Issue(2, "RAM total kecil",
            "RAM %.1f GB kurang lega untuk game modern.".format(totGb),
            "Pakai grafis Rendah dan hapus aplikasi yang tidak dipakai."))

        if (stFree < 10) issues.add(Issue(3, "Penyimpanan hampir penuh",
            "Sisa ruang $stFree%. Ini memperlambat loading dan penulisan data game.",
            "Sisakan minimal 15% kosong. Hapus video, cache, dan aplikasi lama."))
        else if (stFree < 20) issues.add(Issue(1, "Penyimpanan mulai penuh",
            "Sisa ruang $stFree%.", "Bersihkan file yang tidak perlu."))

        if (pct in 0..19 && !plugged) issues.add(Issue(3, "Baterai rendah",
            "Baterai $pct%. Performa sering dibatasi saat baterai tipis.", "Charge dulu hingga di atas 30%."))
        if (plugged) issues.add(Issue(2, "Sedang di-charge",
            "Charging menambah panas dan memicu throttling.", "Cabut charger saat bermain."))

        sb.append("\n== APLIKASI 1 JAM TERAKHIR ==\n")
        if (hasUsageAccess()) {
            val usm = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val list = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 3_600_000, now)
                .filter { it.packageName != packageName && it.lastTimeUsed > now - 3_600_000 && it.totalTimeInForeground > 0 }
                .sortedByDescending { it.totalTimeInForeground }
            for (s in list.take(6)) {
                val name = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(s.packageName, 0)).toString() } catch (e: Exception) { s.packageName }
                sb.append("• $name (${s.totalTimeInForeground / 60000} mnt)\n")
            }
            if (list.isEmpty()) sb.append("Tidak ada data.\n")
            if (list.size >= 8) issues.add(Issue(2, "Terlalu banyak aplikasi dipakai",
                "${list.size} aplikasi aktif dalam 1 jam terakhir, masih bisa berjalan di latar dan menyedot RAM/CPU.",
                "Tutup semua lewat tombol Recent sebelum main."))
        } else {
            sb.append("Belum ada izin Usage Access. Tekan tombol di atas lalu aktifkan untuk Detektor Lag.\n")
        }

        if (issues.isEmpty()) issues.add(Issue(1, "Tidak ada penyebab jelas dari sistem",
            "Suhu, RAM, penyimpanan, dan daya terlihat normal saat ini.",
            "Coba ulangi tepat setelah hp lag. Kalau tetap normal, masalahnya kemungkinan di game (perlu update) atau jaringan (ping tinggi)."))

        issues.sortByDescending { it.lvl }
        sb.append("\n== DUGAAN PENYEBAB TERBESAR ==\n")
        sb.append("👉 ${issues[0].title}\n\n")
        for (i in issues) {
            val tag = when (i.lvl) { 3 -> "🔴"; 2 -> "🟠"; else -> "🟢" }
            sb.append("$tag ${i.title}\n${i.why}\n🔧 ${i.fix}\n\n")
        }
        out.text = sb.toString()
    }
}
