package io.github.otoha.ios

internal data class Cue(val startMs: Long, val text: String, val endMs: Long = Long.MAX_VALUE)

private const val LAST_LRC_DURATION_MS = 5_000L
private const val CLOCK = """(?:(\d{1,6}):)?(\d{2}):([0-5]\d)[.,](\d{1,3})"""
private val timestamp = Regex(CLOCK)
private val interval = Regex("""\S+\s+-->\s+\S+.*""")
private val lyricTime = Regex("""\[(\d{1,6}):([0-5]\d)(?:[.:](\d{1,3}))?\]""")
private val lyricOffset = Regex("""(?im)^\s*\[offset:\s*([+-]?\d{1,12})\s*\]\s*$""")
private val lineBreak = Regex("""(?i)<br\s*/?>""")
private val markup = Regex("""<[^>]*>""")
private val assOverrides = Regex("""\{[^}]*\}""")

// Signed subtitle URLs often omit the extension.
internal fun parseCues(body: String): List<Cue> {
    val source = body.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    return when {
        source.contains("[Events]", ignoreCase = true) -> assCues(source)
        "-->" in source -> timedCues(source)
        else -> lyricCues(source)
    }.sortedBy { it.startMs }
}

private fun cleanText(raw: String): String = raw.replace(lineBreak, "\n").replace(markup, "")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()

private fun milliseconds(fraction: String): Long = fraction.padEnd(3, '0').toLong()

private fun parseTime(raw: String): Long? {
    val parts = timestamp.matchEntire(raw.trim())?.groupValues ?: return null
    val hours = parts[1].toLongOrNull() ?: 0L
    val minutes = parts[2].toLong()
    if (parts[1].isNotEmpty() && minutes >= 60) return null
    return ((hours * 60 + minutes) * 60 + parts[3].toLong()) * 1_000 + milliseconds(parts[4])
}

private fun lyricCues(source: String): List<Cue> {
    val offset = lyricOffset.findAll(source).lastOrNull()?.groupValues?.get(1)?.toLong() ?: 0L
    val starts = mutableListOf<Cue>()
    for (line in source.lineSequence()) {
        val stamps = lyricTime.findAll(line).toList()
        val last = stamps.lastOrNull() ?: continue
        val text = cleanText(line.substring(last.range.last + 1))
        for (stamp in stamps) {
            val (_, minutes, seconds, fraction) = stamp.groupValues
            val time = (minutes.toLong() * 60 + seconds.toLong()) * 1_000 + milliseconds(fraction)
            starts += Cue((time + offset).coerceAtLeast(0), text)
        }
    }
    // Simultaneous translations end at the next (even blank) cue.
    val groups = starts.groupBy { it.startMs }
    val times = groups.keys.sorted()
    return times.flatMapIndexed { index, start ->
        val end = times.getOrNull(index + 1) ?: (start + LAST_LRC_DURATION_MS)
        groups.getValue(start).filter { it.text.isNotBlank() }.map { it.copy(endMs = end) }
    }
}

private fun timedCues(source: String): List<Cue> = buildList {
    val lines = source.lines()
    var index = 0
    while (index < lines.size) {
        val line = lines[index++].trim()
        if (line == "NOTE" || line.startsWith("NOTE ") || line == "STYLE" || line == "REGION") {
            while (index < lines.size && lines[index].isNotBlank()) index++
            continue
        }
        if (!interval.matches(line)) continue
        val start = parseTime(line.substringBefore("-->")) ?: continue
        val end = parseTime(line.substringAfter("-->").trim().substringBefore(' ')) ?: continue
        val body = mutableListOf<String>()
        while (index < lines.size && lines[index].isNotBlank() && !interval.matches(lines[index].trim())) {
            body += lines[index++].trim()
        }
        val text = cleanText(body.joinToString("\n"))
        if (end > start && text.isNotEmpty()) add(Cue(start, text, end))
    }
}

private fun assCues(source: String): List<Cue> = buildList {
    var inEvents = false
    var columns = "layer,start,end,style,name,marginl,marginr,marginv,effect,text".split(',')
    for (rawLine in source.lineSequence()) {
        val line = rawLine.trim()
        if (line.startsWith('[')) inEvents = line.equals("[Events]", ignoreCase = true)
        if (!inEvents) continue
        if (line.startsWith("Format:", ignoreCase = true)) {
            columns = line.substringAfter(':').split(',').map { it.trim().lowercase() }
        }
        if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
        val fields = line.substringAfter(':').split(',')
        val extra = fields.size - columns.size
        val textIndex = columns.indexOf("text")
        if (extra < 0 || textIndex < 0) continue
        // Additional commas always belong to the text field.
        fun time(name: String): Long? {
            val index = columns.indexOf(name)
            if (index < 0) return null
            return parseTime(fields[if (index < textIndex) index else index + extra])
        }
        val start = time("start") ?: continue
        val end = time("end") ?: continue
        val text = fields.subList(textIndex, textIndex + extra + 1).joinToString(",")
            .replace(assOverrides, "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").trim()
        if (end > start && text.isNotEmpty()) add(Cue(start, text, end))
    }
}
