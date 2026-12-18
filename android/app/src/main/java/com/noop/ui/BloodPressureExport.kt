package com.noop.ui

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.noop.analytics.BloodPressureStats
import com.noop.data.BpPerson
import com.noop.data.BpReading
import com.noop.data.BpSource
import com.noop.data.BpValidation
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** CSV / PDF export and CSV import for the Blood Pressure tracker. All files stay in the app cache and
 *  leave the device only through the system share sheet the user opens. */
internal object BloodPressureExport {

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val PRETTY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

    private fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "person" }

    private fun csvField(s: String?): String {
        if (s == null) return ""
        return if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun csv(person: BpPerson, readings: List<BpReading>, zone: ZoneId): String = buildString {
        append("date,time,systolic,diastolic,pulse,arm,position,note,source,person\n")
        for (r in readings) {
            val t = Instant.ofEpochSecond(r.takenAt).atZone(zone)
            append(DATE.format(t)).append(',').append(TIME.format(t)).append(',')
            append(r.systolic).append(',').append(r.diastolic).append(',')
            append(r.pulse?.toString() ?: "").append(',')
            append(csvField(r.arm)).append(',').append(csvField(r.position)).append(',')
            append(csvField(r.note)).append(',').append(r.source.raw).append(',')
            append(csvField(person.name)).append('\n')
        }
    }

    fun shareCsv(ctx: Context, person: BpPerson, readings: List<BpReading>, zone: ZoneId) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "noop-blood-pressure-${safeName(person.name)}.csv")
        file.writeText(csv(person, readings, zone))
        share(ctx, file, "text/csv", "Blood pressure readings")
    }

    /** Parse a CSV with at least date, time, systolic and diastolic columns (header names, any order). */
    fun parseCsv(text: String, personId: String, zone: ZoneId): List<BpReading> {
        val lines = text.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList()
        val header = splitCsv(lines.first()).map { it.trim().lowercase(Locale.US) }
        fun col(vararg names: String) = header.indexOfFirst { h -> names.any { h == it || h.startsWith(it) } }
        val iDate = col("date"); val iTime = col("time"); val iSys = col("systolic", "sys")
        val iDia = col("diastolic", "dia"); val iPul = col("pulse", "pul", "heart")
        val iArm = col("arm"); val iPos = col("position"); val iNote = col("note")
        if (iDate < 0 || iSys < 0 || iDia < 0) return emptyList()
        val out = ArrayList<BpReading>()
        for (line in lines.drop(1)) {
            val f = splitCsv(line)
            fun get(i: Int) = if (i in f.indices) f[i].trim() else ""
            val date = runCatching { LocalDate.parse(get(iDate), DATE) }.getOrNull() ?: continue
            val time = if (iTime >= 0) runCatching { LocalTime.parse(get(iTime).padStart(5, '0'), TIME) }.getOrNull() ?: LocalTime.NOON else LocalTime.NOON
            val sys = get(iSys).toIntOrNull(); val dia = get(iDia).toIntOrNull()
            val pul = get(iPul).toIntOrNull()
            if (BpValidation.problem(sys, dia, pul) != null) continue
            out += BpReading(
                personId = personId,
                takenAt = date.atTime(time).atZone(zone).toEpochSecond(),
                systolic = sys!!, diastolic = dia!!, pulse = pul,
                arm = get(iArm).ifEmpty { null }, position = get(iPos).ifEmpty { null },
                note = get(iNote).ifEmpty { null }, source = BpSource.CSV,
            )
        }
        return out
    }

    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cur.toString(); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    /** A one-to-several page A4 report: summary, averages, trend chart and the reading table. */
    fun sharePdf(
        ctx: Context,
        person: BpPerson,
        readings: List<BpReading>,
        rangeLabel: String,
        zone: ZoneId,
        showCategories: Boolean,
    ) {
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 40f
        val title = Paint().apply { textSize = 20f; isFakeBoldText = true; isAntiAlias = true }
        val body = Paint().apply { textSize = 11f; isAntiAlias = true }
        val small = Paint().apply { textSize = 9f; isAntiAlias = true; color = 0xFF666666.toInt() }
        val line = Paint().apply { strokeWidth = 1.5f; isAntiAlias = true; style = Paint.Style.STROKE }
        val dot = Paint().apply { isAntiAlias = true }

        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
        var c = page.canvas
        var y = margin + 10f
        c.drawText("Blood pressure report", margin, y, title); y += 20f
        c.drawText("${person.name} · $rangeLabel · generated ${PRETTY.format(LocalDate.now(zone))}", margin, y, small); y += 22f

        val s = BloodPressureStats.summarize(readings)
        if (s == null) {
            c.drawText("No readings in this period.", margin, y, body)
        } else {
            val first = BloodPressureStats.localDate(readings.first().takenAt, zone)
            val last = BloodPressureStats.localDate(readings.last().takenAt, zone)
            c.drawText("${s.count} readings, ${PRETTY.format(first)} to ${PRETTY.format(last)}", margin, y, body); y += 16f
            c.drawText(
                "Average ${s.systolic.toInt()}/${s.diastolic.toInt()} mmHg" +
                    (s.pulse?.let { ", pulse ${it.toInt()} bpm" } ?: ""), margin, y, body,
            ); y += 16f
            val (am, pm) = BloodPressureStats.morningEvening(readings, zone)
            c.drawText(
                "Morning (04-12): " + (am?.let { "${it.systolic.toInt()}/${it.diastolic.toInt()} (${it.count})" } ?: "no readings") +
                    "    Evening (17-24): " + (pm?.let { "${it.systolic.toInt()}/${it.diastolic.toInt()} (${it.count})" } ?: "no readings"),
                margin, y, body,
            ); y += 16f
            if (showCategories) {
                c.drawText("Guideline band of the average (ACC/AHA 2017, not a diagnosis): " +
                    BloodPressureStats.category(s.systolic, s.diastolic).label, margin, y, body); y += 16f
            }
            y += 10f

            // Trend chart: every reading as a sys/dia pair plus the 7-day rolling averages.
            val chartTop = y; val chartH = 200f; val left = margin + 26f; val right = w - margin
            val lo = (((readings.minOf { it.diastolic } - 8) / 10) * 10).toFloat()
            val hi = (((readings.maxOf { it.systolic } + 8) / 10 + 1) * 10).toFloat()
            val t0 = readings.first().takenAt.toFloat(); val t1 = maxOf(readings.last().takenAt.toFloat(), t0 + 1f)
            fun px(ts: Long) = left + (ts - t0) / (t1 - t0) * (right - left)
            fun py(v: Double) = chartTop + chartH - ((v.toFloat() - lo) / (hi - lo)) * chartH
            val grid = Paint().apply { color = 0xFFDDDDDD.toInt(); strokeWidth = 0.7f }
            var g = lo
            while (g <= hi) {
                c.drawLine(left, py(g.toDouble()), right, py(g.toDouble()), grid)
                c.drawText(g.toInt().toString(), margin, py(g.toDouble()) + 3f, small)
                g += 20f
            }
            for (r in readings) {
                val x = px(r.takenAt)
                dot.color = 0xFFBBBBBB.toInt(); c.drawLine(x, py(r.diastolic.toDouble()), x, py(r.systolic.toDouble()), dot)
                dot.color = 0xFFD9475B.toInt(); c.drawCircle(x, py(r.systolic.toDouble()), 2.2f, dot)
                dot.color = 0xFF3B82C4.toInt(); c.drawCircle(x, py(r.diastolic.toDouble()), 2.2f, dot)
            }
            val roll = BloodPressureStats.rollingMeans(readings, zone)
            fun noon(d: LocalDate) = d.atTime(12, 0).atZone(zone).toEpochSecond()
            for ((sel, color) in listOf<Pair<(BloodPressureStats.DayMean) -> Double, Int>>(
                { m: BloodPressureStats.DayMean -> m.systolic } to 0xFFD9475B.toInt(),
                { m: BloodPressureStats.DayMean -> m.diastolic } to 0xFF3B82C4.toInt(),
            )) {
                line.color = color
                for (i in 1 until roll.size) {
                    c.drawLine(px(noon(roll[i - 1].date)), py(sel(roll[i - 1])), px(noon(roll[i].date)), py(sel(roll[i])), line)
                }
            }
            y = chartTop + chartH + 14f
            c.drawText("Dots: each reading (red systolic, blue diastolic). Lines: 7-day rolling average.", margin, y, small)
            y += 24f

            // Reading table, newest first.
            val cols = floatArrayOf(margin, margin + 90f, margin + 140f, margin + 220f, margin + 270f, margin + 330f)
            fun header() {
                listOf("Date", "Time", "mmHg", "Pulse", "Arm", "Note").forEachIndexed { i, t -> c.drawText(t, cols[i], y, small) }
                y += 14f
            }
            header()
            for (r in readings.asReversed()) {
                if (y > h - margin) {
                    doc.finishPage(page)
                    pageNo++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
                    c = page.canvas
                    y = margin + 10f
                    header()
                }
                val t = Instant.ofEpochSecond(r.takenAt).atZone(zone)
                c.drawText(PRETTY.format(t), cols[0], y, body)
                c.drawText(TIME.format(t), cols[1], y, body)
                c.drawText("${r.systolic}/${r.diastolic}", cols[2], y, body)
                c.drawText(r.pulse?.toString() ?: "—", cols[3], y, body)
                c.drawText(r.arm ?: "", cols[4], y, body)
                c.drawText((listOfNotNull(r.position, r.note).joinToString(" · ")).take(40), cols[5], y, body)
                y += 15f
            }
        }
        doc.finishPage(page)
        val dir = File(ctx.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "noop-blood-pressure-${safeName(person.name)}.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        share(ctx, file, "application/pdf", "Blood pressure report")
    }

    private fun share(ctx: Context, file: File, mime: String, subject: String) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}