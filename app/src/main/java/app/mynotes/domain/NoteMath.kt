package app.mynotes.domain

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs

/** Why a calculation has no result. The screen turns this into words. */
enum class MathError { SYNTAX, UNKNOWN_NAME, DIVIDE_BY_ZERO, NOT_REAL, TOO_LARGE, ARGUMENTS, TOO_DEEP }

class MathException(val error: MathError, val detail: String = "") : Exception(error.name + " " + detail)

/** What one line of a note means to the calculator. */
sealed interface MathLine {
    /** The line ends with "=" and [value] belongs after it. */
    data class Result(val value: String) : MathLine
    data class Failed(val error: MathError, val detail: String, val from: Int, val to: Int) : MathLine
    /** `y = 5x + 3`: can be drawn as a graph. */
    data class Equation(val text: String) : MathLine
    data class Definition(val name: String) : MathLine
}

/** A formula that was read once and can be evaluated many times. */
class Formula internal constructor(private val node: Node, val names: Set<String>) {
    fun eval(scope: Scope): Double = node.eval(scope)
}

internal fun interface Node { fun eval(s: Scope): Double }

class Scope(private val vars: Map<String, Double> = emptyMap(), private val functions: Map<String, Pair<List<String>, Formula>> = emptyMap(), private val depth: Int = 0) {
    fun value(n: String): Double = vars[n] ?: throw MathException(MathError.UNKNOWN_NAME, n)
    fun with(v: Map<String, Double>) = Scope(vars + v, functions, depth)
    fun isFunction(n: String) = n in functions
    fun call(n: String, a: List<Double>): Double {
        if (depth > 40) throw MathException(MathError.TOO_DEEP, n)
        val (params, body) = functions[n] ?: throw MathException(MathError.UNKNOWN_NAME, n)
        if (params.size != a.size) throw MathException(MathError.ARGUMENTS, n)
        return body.eval(Scope(vars + params.zip(a), functions, depth + 1))
    }
}

/**
 * The calculator inside notes. Understands numbers (also Khmer digits), + - × ÷ ^ % !, brackets, common
 * functions, and names given a value on an earlier line.
 */
object NoteMath {
    private val constants = mapOf("pi" to Math.PI, "π" to Math.PI, "e" to Math.E)
    private val one: Map<String, (Double) -> Double> = mapOf(
        "sqrt" to { x -> Math.sqrt(x) }, "cbrt" to { x -> Math.cbrt(x) }, "sin" to { x -> Math.sin(x) }, "cos" to { x -> Math.cos(x) }, "tan" to { x -> if (abs(Math.cos(x)) < 1e-15) Double.NaN else Math.tan(x) },
        "asin" to { x -> Math.asin(x) }, "acos" to { x -> Math.acos(x) }, "atan" to { x -> Math.atan(x) }, "ln" to { x -> if (x > 0) Math.log(x) else Double.NaN }, "log" to { x -> if (x > 0) Math.log10(x) else Double.NaN },
        "exp" to { x -> Math.exp(x) }, "abs" to { x -> abs(x) }, "round" to { x -> Math.floor(x + 0.5) }, "floor" to { x -> Math.floor(x) }, "ceil" to { x -> Math.ceil(x) },
    )
    private val many: Map<String, (List<Double>) -> Double> = mapOf("min" to { l -> l.min() }, "max" to { l -> l.max() }, "sum" to { l -> l.sum() }, "average" to { l -> l.average() }, "avg" to { l -> l.average() })
    private fun builtIn(n: String) = n in one || n in many

    private const val CURRENCY = "$€£¥៛฿"
    private fun nameStart(c: Char) = c.isLetter() || c == '_'
    private fun namePart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '\u200B' || Character.getType(c).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }

    // --- Reading a formula -------------------------------------------------------------------------------

    /** [known] tells which names are values, so that "2x" and "xy" can be read as products. */
    fun parse(text: String, known: Set<String> = emptySet(), functions: Set<String> = emptySet()): Formula = Parser(text, known, functions).run()

    private class Parser(private val s: String, private val known: Set<String>, private val functions: Set<String>) {
        private var p = 0; private var depth = 0
        private val names = HashSet<String>()
        private fun fail(): Nothing = throw MathException(MathError.SYNTAX, s.getOrNull(p)?.toString().orEmpty())
        private fun skip() { while (p < s.length && (s[p].isWhitespace() || s[p] == '\u200B' || s[p] in CURRENCY)) p++ }
        private fun peek(): Char? { skip(); return s.getOrNull(p) }
        private fun take(vararg c: Char): Char? = peek()?.takeIf { it in c }?.also { p++ }

        fun run(): Formula { val n = sum(); if (peek() != null) fail(); return Formula(n, names) }

        private fun sum(): Node {
            if (++depth > 60) throw MathException(MathError.TOO_DEEP)
            var a = product()
            while (true) {
                val op = take('+', '-', '−', '–') ?: break
                val b = product(); val l = a; val r = b.node; val plus = op == '+'
                // "200 + 10%" means ten percent of 200, as on every pocket calculator.
                a = Part({ sc -> val x = l.node.eval(sc); val y = r.eval(sc).let { if (b.percent) x * it else it }; if (plus) x + y else x - y })
            }
            depth--
            return a.node
        }

        private class Part(val node: Node, val percent: Boolean = false)

        private fun product(): Part {
            var a = unary()
            while (true) {
                val c = peek() ?: break
                val l = a.node
                when {
                    c in "*×·∙" -> { p++; val r = unary().node; a = Part({ l.eval(it) * r.eval(it) }) }
                    c in "/÷" -> { p++; val r = unary().node; a = Part({ val d = r.eval(it); if (d == 0.0) throw MathException(MathError.DIVIDE_BY_ZERO); l.eval(it) / d }) }
                    // 2x, 3(4 + 1): no sign between them means times. Two numbers in a row are a typing mistake.
                    c == '(' || nameStart(c) || c == '√' || c == 'π' -> { val r = power().node; a = Part({ l.eval(it) * r.eval(it) }) }
                    else -> break
                }
            }
            return a
        }

        private fun unary(): Part = when (take('-', '−', '–', '+')) { null -> power(); '+' -> unary(); else -> { val n = unary(); Part({ -n.node.eval(it) }, n.percent) } }

        private fun power(): Part {
            var a = atom(); var pc = false
            while (true) {
                if (take('!') != null) { val l = a; a = Node { factorial(l.eval(it)) } }
                else if (take('²') != null) { val l = a; a = Node { l.eval(it).let { x -> x * x } } }
                else if (take('³') != null) { val l = a; a = Node { l.eval(it).let { x -> x * x * x } } }
                else if (take('%') != null) { val l = a; a = Node { l.eval(it) / 100 }; pc = true }
                else break
            }
            if (take('^') != null) { val l = a; val r = unary().node; return Part({ Math.pow(l.eval(it), r.eval(it)) }) }
            return Part(a, pc)
        }

        private fun factorial(x: Double): Double {
            if (x < 0 || x != Math.floor(x)) throw MathException(MathError.NOT_REAL)
            if (x > 170) throw MathException(MathError.TOO_LARGE)
            var r = 1.0; for (i in 2..x.toInt()) r *= i; return r
        }

        private fun atom(): Node {
            val c = peek() ?: fail()
            if (c == '(' || c == '[') { p++; val n = sum(); if (take(if (c == '(') ')' else ']') == null) fail(); return n }
            if (c == '√') { p++; val n = power().node; return Node { Math.sqrt(n.eval(it)) } }
            if (Character.isDigit(c) || c == '.') return number()
            if (c == 'π') { p++; return Node { Math.PI } }
            if (nameStart(c)) return name()
            fail()
        }

        private fun number(): Node {
            val b = StringBuilder(); var dot = false
            while (p < s.length) {
                val c = s[p]
                if (Character.isDigit(c)) b.append(Character.digit(c, 10))
                else if (c == '.' && !dot && s.getOrNull(p + 1)?.let { Character.isDigit(it) } == true) { dot = true; b.append('.') }
                // 1,250,000: a comma counts as a separator only in front of exactly three digits.
                else if (c == ',' && !dot && b.isNotEmpty() && (1..3).all { s.getOrNull(p + it)?.let { d -> Character.isDigit(d) } == true } && s.getOrNull(p + 4)?.let { Character.isDigit(it) } != true) Unit
                else break
                p++
            }
            val v = b.toString().toDoubleOrNull() ?: fail()
            return Node { v }
        }

        private fun name(): Node {
            val a = p; while (p < s.length && namePart(s[p])) p++
            val n = key(s.substring(a, p))
            if (n !in known && peek() == '(' && (builtIn(n) || n in functions)) {
                p++; val args = ArrayList<Node>()
                if (peek() != ')') do args.add(sum()) while (take(',', ';') != null)
                if (take(')') == null) fail()
                one[n]?.takeIf { n !in functions }?.let { f -> if (args.size != 1) throw MathException(MathError.ARGUMENTS, n); return Node { f(args[0].eval(it)) } }
                many[n]?.takeIf { n !in functions }?.let { f -> if (args.isEmpty()) throw MathException(MathError.ARGUMENTS, n); return Node { sc -> f(args.map { it.eval(sc) }) } }
                return Node { sc -> sc.call(n, args.map { it.eval(sc) }) }
            }
            if (n !in known) {
                constants[n]?.let { v -> return Node { v } }
                // "xy" where x and y have values is a product.
                if (n.length > 1 && n.all { it.toString() in known }) { names.addAll(n.map { it.toString() }); return Node { sc -> n.fold(1.0) { r, ch -> r * sc.value(ch.toString()) } } }
            }
            names.add(n)
            return Node { it.value(n) }
        }
    }

    /** Names are compared without upper and lower case and without invisible Khmer word breaks. */
    fun key(name: String) = name.replace("\u200B", "").lowercase()

    // --- Notes -------------------------------------------------------------------------------------------

    private val definition = Regex("""^\s*([\p{L}_][\p{L}\p{N}\p{M}_\u200B]*)\s*(?:\(\s*([\p{L}_][\p{L}\p{N}_]*(?:\s*,\s*[\p{L}_][\p{L}\p{N}_]*)*)\s*\))?\s*=\s*(\S.*?)\s*$""")

    /** Works through a note from top to bottom. The answer has one entry per line; null means "not maths". */
    fun solve(lines: List<String>): List<MathLine?> {
        if (lines.none { '=' in it }) return arrayOfNulls<MathLine>(lines.size).asList()
        val vars = HashMap<String, Double>(); val fns = HashMap<String, Pair<List<String>, Formula>>()
        return lines.map { raw ->
            if ('=' !in raw || raw.length > 400) return@map null
            val line = raw.trimEnd()
            if (line.endsWith("=")) return@map ask(line, vars, fns)
            val m = definition.matchEntire(line) ?: return@map null
            val name = key(m.groupValues[1]); val params = m.groupValues[2].split(',').map { key(it.trim()) }.filter { it.isNotEmpty() }
            val body = m.groupValues[3]
            // "total = a + b = " was handled above; "x = 3 = 3" is not maths.
            if ('=' in body) return@map null
            try {
                if (params.isNotEmpty()) { fns[name] = params to parse(body, vars.keys + params, fns.keys + name); return@map MathLine.Definition(name) }
                val f = parse(body, vars.keys + (if (name == "y") setOf("x") else emptySet()), fns.keys)
                if (name == "y" && "x" in f.names && "x" !in vars) return@map if ((f.names - vars.keys - "x").isEmpty()) MathLine.Equation(line.trim()) else null
                vars[name] = finite(f.eval(Scope(vars, fns)))
                MathLine.Definition(name)
            } catch (e: MathException) { null } // Text such as "Note = important" is simply text.
        }
    }

    private fun ask(line: String, vars: MutableMap<String, Double>, fns: Map<String, Pair<List<String>, Formula>>): MathLine? {
        var text = line.dropLast(1).trimEnd()
        // "total = a + b =" both names the value and asks for it.
        var name: String? = null
        val eq = text.lastIndexOf('=')
        if (eq >= 0) { definition.matchEntire(text)?.let { if (it.groupValues[2].isEmpty()) name = key(it.groupValues[1]) }; text = text.substring(eq + 1) }
        val offset = if (eq >= 0) eq + 1 else 0
        val scope = Scope(vars, fns)
        var first: Pair<MathException, Int>? = null
        // "Lunch 5 + 3 =": the longest ending that is a formula counts.
        val signs = "+-−–*×·÷/^%,"
        val starts = listOf(0) + text.indices.filter { i -> i > 0 && (text[i - 1].isWhitespace() || text[i - 1] == ':') && !text[i].isWhitespace() && text[i] !in "+*×·÷/^%!,)" && text.substring(0, i).trimEnd().lastOrNull()?.let { it in signs } != true }
        for (st in starts) {
            val part = text.substring(st)
            if (part.isBlank()) continue
            try {
                val v = finite(parse(part, vars.keys, fns.keys).eval(scope))
                // A lone number or an ordinary word with "=" behind it is not a question, unless it names a value.
                if (part.all { Character.isDigit(it) || it in ".,$CURRENCY " }) { if (name == null) continue else return MathLine.Definition(name!!) }
                name?.let { vars[it] = v }
                return MathLine.Result(format(v))
            } catch (e: MathException) { if (looksLikeMaths(part) && (first == null || first.first.error == MathError.SYNTAX || first.first.error == MathError.UNKNOWN_NAME)) first = e to st }
        }
        val (e, st) = first ?: return null
        return MathLine.Failed(e.error, e.detail, offset + st + (text.substring(st).length - text.substring(st).trimStart().length), offset + text.length)
    }

    private fun looksLikeMaths(s: String): Boolean = s.any { Character.isDigit(it) } && s.any { it in "+-−–*×÷/^%!√(" }

    private fun finite(v: Double): Double = when { v.isNaN() -> throw MathException(MathError.NOT_REAL); v.isInfinite() -> throw MathException(MathError.TOO_LARGE); else -> v }

    /** At most ten significant digits, with separators, so 0.1 + 0.2 is 0.3. */
    fun format(v: Double): String {
        if (v == 0.0) return "0"
        val b = BigDecimal(v).round(MathContext(10)).stripTrailingZeros()
        if (abs(v) >= 1e15 || abs(v) < 1e-9) return b.toString().replace("E+", " × 10^").replace("E", " × 10^")
        val s = b.toPlainString(); val neg = s.startsWith("-"); val whole = s.removePrefix("-").substringBefore('.'); val frac = s.substringAfter('.', "")
        return (if (neg) "−" else "") + whole.reversed().chunked(3).joinToString(",").reversed() + if (frac.isEmpty()) "" else ".$frac"
    }

    /** Reads `y = …` for drawing. Null if it cannot be drawn. [lines] supplies values defined in the note. */
    fun graph(equation: String, lines: List<String> = emptyList()): ((Double) -> Double)? {
        val vars = HashMap<String, Double>(); val fns = HashMap<String, Pair<List<String>, Formula>>()
        for (l in lines) definition.matchEntire(l.trimEnd().removeSuffix("="))?.let { m ->
            val n = key(m.groupValues[1]); if (n == "y" || n == "x") return@let
            try { if (m.groupValues[2].isEmpty()) vars[n] = finite(parse(m.groupValues[3], vars.keys, fns.keys).eval(Scope(vars, fns))) else { val ps = m.groupValues[2].split(',').map { key(it.trim()) }; fns[n] = ps to parse(m.groupValues[3], vars.keys + ps, fns.keys + n) } } catch (e: MathException) { }
        }
        val body = equation.substringAfter('=', "").ifBlank { return null }
        val f = try { parse(body, vars.keys + "x", fns.keys) } catch (e: MathException) { return null }
        if ((f.names - vars.keys - "x").isNotEmpty()) return null
        val base = Scope(vars, fns)
        return { x -> try { f.eval(base.with(mapOf("x" to x))) } catch (e: MathException) { Double.NaN } }
    }
}
