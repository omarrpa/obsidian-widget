package com.obsidianwidget

/**
 * Operaciones puras sobre las líneas de una nota Markdown (tareas, bloques, secciones).
 * Un "bloque" es una línea más las líneas siguientes con más indentación (subtareas, notas).
 */
object MdOps {
    val TASK = Regex("""^(\s*)[-*+]\s+\[([ xX\-/>])\]\s?(.*)$""")
    val HEADING = Regex("""^(#{1,6})\s+(.+?)\s*#*\s*$""")
    private val CAPTURE_PREFIX = Regex("""^(?:[-*+]\s+)?(?:\[[ xX]\]\s*)?""")

    fun indentOf(line: String): Int {
        var n = 0
        for (c in line) {
            when (c) {
                '\t' -> n += 4
                ' ' -> n += 1
                else -> return n
            }
        }
        return n
    }

    fun isTask(line: String): Boolean = TASK.matches(line)

    fun isChecked(line: String): Boolean =
        TASK.matchEntire(line)?.groupValues?.get(2)?.lowercase() == "x"

    fun taskText(line: String): String = TASK.matchEntire(line)?.groupValues?.get(3) ?: line

    fun frontmatterEnd(lines: List<String>): Int {
        if (lines.firstOrNull()?.trim() != "---") return -1
        for (i in 1 until lines.size) if (lines[i].trim() == "---") return i
        return -1
    }

    /** Índice exclusivo del final del bloque que empieza en [start]. */
    fun blockEnd(lines: List<String>, start: Int): Int {
        val base = indentOf(lines[start])
        var i = start + 1
        while (i < lines.size && lines[i].isNotBlank() && indentOf(lines[i]) > base) i++
        return i
    }

    fun setTask(line: String, text: String? = null, checked: Boolean? = null): String {
        val m = TASK.matchEntire(line) ?: return line
        val state = when (checked) {
            null -> m.groupValues[2]
            true -> "x"
            false -> " "
        }
        return "${m.groupValues[1]}- [$state] ${text ?: m.groupValues[3]}"
    }

    fun toggle(line: String): String = setTask(line, checked = !isChecked(line))

    fun headingIndex(lines: List<String>, title: String): Int {
        val fm = frontmatterEnd(lines)
        for (i in (fm + 1) until lines.size) {
            val m = HEADING.matchEntire(lines[i]) ?: continue
            if (m.groupValues[2].trim().equals(title.trim(), ignoreCase = true)) return i
        }
        return -1
    }

    /** Limpia lo que el usuario escribe: quita "- ", "- [ ]" iniciales. */
    fun cleanCapture(text: String): String = CAPTURE_PREFIX.replace(text.trim(), "").trim()

    /**
     * Inserta [newLines] en la sección [heading] (al final o al principio) o al final de la nota.
     * Devuelve el índice de la primera línea insertada.
     */
    fun insertInSection(lines: MutableList<String>, newLines: List<String>, heading: String?, top: Boolean): Int {
        if (newLines.isEmpty()) return -1
        val h = heading?.let { headingIndex(lines, it) } ?: -1
        var pos: Int
        if (h >= 0) {
            val level = HEADING.matchEntire(lines[h])!!.groupValues[1].length
            var end = h + 1
            while (end < lines.size) {
                val m = HEADING.matchEntire(lines[end])
                if (m != null && m.groupValues[1].length <= level) break
                end++
            }
            if (top) {
                pos = h + 1
                while (pos < end && (lines[pos].isBlank() || lines[pos].trimStart().startsWith("%%"))) pos++
            } else {
                pos = end
                while (pos > h + 1 && lines[pos - 1].isBlank()) pos--
            }
        } else {
            pos = lines.size
            while (pos > 0 && lines[pos - 1].isBlank()) pos--
        }
        lines.addAll(pos, newLines)
        return pos
    }

    fun insertTasks(lines: MutableList<String>, texts: List<String>, heading: String?, top: Boolean): Int =
        insertInSection(
            lines,
            texts.map(::cleanCapture).filter { it.isNotEmpty() }.map { "- [ ] $it" },
            heading,
            top
        )

    fun deleteBlock(lines: MutableList<String>, start: Int) {
        val end = blockEnd(lines, start)
        repeat(end - start) { lines.removeAt(start) }
    }

    /** delta +1 indenta (tab), -1 desindenta el bloque entero. */
    fun shiftBlock(lines: MutableList<String>, start: Int, delta: Int): Boolean {
        val end = blockEnd(lines, start)
        if (delta < 0 && indentOf(lines[start]) == 0) return false
        if (delta > 0) {
            // Solo se indenta si hay una tarea/elemento anterior que pueda ser padre
            var p = start - 1
            while (p >= 0 && lines[p].isNotBlank() && indentOf(lines[p]) > indentOf(lines[start])) p--
            if (p < 0 || lines[p].isBlank() || !lines[p].trimStart().startsWith("-")) return false
        }
        for (k in start until end) {
            val l = lines[k]
            lines[k] = if (delta > 0) "\t$l" else when {
                l.startsWith("\t") -> l.substring(1)
                l.startsWith("    ") -> l.substring(4)
                l.startsWith("  ") -> l.substring(2)
                else -> l.trimStart()
            }
        }
        return true
    }

    /** Mueve el bloque con su hermano anterior (dir=-1) o siguiente (dir=+1). Devuelve el nuevo inicio o -1. */
    fun moveBlock(lines: MutableList<String>, start: Int, dir: Int): Int {
        val base = indentOf(lines[start])
        val end = blockEnd(lines, start)
        if (dir < 0) {
            var p = start - 1
            while (p >= 0 && lines[p].isNotBlank() && indentOf(lines[p]) > base) p--
            if (p < 0 || !isTask(lines[p]) || indentOf(lines[p]) != base) return -1
            val block = lines.subList(start, end).toList()
            repeat(end - start) { lines.removeAt(start) }
            lines.addAll(p, block)
            return p
        } else {
            if (end >= lines.size || !isTask(lines[end]) || indentOf(lines[end]) != base) return -1
            val nextEnd = blockEnd(lines, end)
            val next = lines.subList(end, nextEnd).toList()
            repeat(nextEnd - end) { lines.removeAt(end) }
            lines.addAll(start, next)
            return start + next.size
        }
    }
}
