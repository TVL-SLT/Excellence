package com.excellence.assistant.tools

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

data class MathAnswer(val expression: String, val result: Double)

/**
 * Local arithmetic — no AI needed. Supports + - * / % ^ parentheses and
 * decimals, with the working shown as "expression = result".
 */
object CalculatorEngine {

    private val PREFIXES = listOf(
        "what is", "what's", "calculate", "calc", "compute", "how much is", "solve", "evaluate"
    )

    /**
     * If [raw] looks like a maths expression (optionally behind "what is …" /
     * "calculate …"), returns the evaluated answer. Otherwise null, so chat
     * falls through to EX normally.
     */
    fun tryEvaluate(raw: String): MathAnswer? {
        var expr = raw.trim().trimEnd('?', '=').trim()
        if (expr.isEmpty()) return null
        val lower = expr.lowercase()
        var hadPrefix = false
        for (p in PREFIXES) {
            if (lower == p || lower.startsWith("$p ")) {
                expr = expr.substring(p.length).trim()
                hadPrefix = true
                break
            }
        }
        if (expr.isEmpty()) return null

        val allowed = expr.all { c ->
            c.isDigit() || c == '.' || c == '+' || c == '-' || c == '*' || c == '/' ||
                c == '%' || c == '^' || c == '(' || c == ')' || c == 'x' || c == 'X' ||
                c == '×' || c == '÷' || c == ',' || c.isWhitespace()
        }
        if (!allowed) return null
        val hasDigit = expr.any { it.isDigit() }
        val hasOperator = expr.any { it in "+-*/%×÷^" }
        if (!hasDigit) return null
        if (!hasOperator && !hadPrefix) return null

        return try {
            val normalized = normalize(expr)
            val value = evaluate(normalized)
            if (value.isNaN() || value.isInfinite()) null else MathAnswer(normalized, value)
        } catch (e: Exception) {
            null
        }
    }

    fun formatResult(value: Double): String {
        val rounded = value.roundToLong()
        if (abs(value - rounded) < 1e-9 && abs(value) < 1e15) return rounded.toString()
        var s = String.format(Locale.US, "%.6f", value)
        if (s.contains('.')) {
            s = s.trimEnd('0').trimEnd('.')
        }
        return s
    }

    /** "12*8+3 = 99" style working line. */
    fun workingLine(answer: MathAnswer): String {
        val pretty = answer.expression.replace("*", "×").replace("/", "÷")
        return "$pretty = ${formatResult(answer.result)}"
    }

    private fun normalize(expr: String): String {
        var s = expr.replace(",", "")
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("–", "-")
            .replace("x", "*")
            .replace("X", "*")
            .filter { !it.isWhitespace() }
        // implicit multiplication: 2(3+1) → 2*(3+1), )( → )*(
        val sb = StringBuilder()
        for (i in s.indices) {
            val c = s[i]
            sb.append(c)
            if (i + 1 < s.length) {
                val next = s[i + 1]
                val prevIsValue = c.isDigit() || c == '.'
                if ((prevIsValue && next == '(') ||
                    (c == ')' && (next.isDigit() || next == '(' || next == '.'))
                ) {
                    sb.append('*')
                }
            }
        }
        return sb.toString()
    }

    private sealed class Tok {
        data class Num(val v: Double) : Tok()
        data class Op(val symbol: String, val unary: Boolean = false) : Tok()
    }

    private fun tokenize(s: String): MutableList<Tok> {
        val tokens = mutableListOf<Tok>()
        var i = 0
        var expectValue = true
        while (i < s.length) {
            val c = s[i]
            when {
                c.isDigit() || c == '.' -> {
                    var j = i
                    var dots = 0
                    while (j < s.length && (s[j].isDigit() || s[j] == '.')) {
                        if (s[j] == '.') dots++
                        j++
                    }
                    if (dots > 1) throw IllegalArgumentException("Bad number")
                    val text = s.substring(i, j)
                    tokens.add(Tok.Num(text.toDoubleOrNull() ?: throw IllegalArgumentException("Bad number $text")))
                    expectValue = false
                    i = j
                }
                c == '+' || c == '-' -> {
                    if (expectValue && c == '-') {
                        tokens.add(Tok.Op("u-", unary = true))
                    } else if (!expectValue) {
                        tokens.add(Tok.Op(c.toString()))
                    } else if (c == '+') {
                        // unary plus: ignore
                    } else {
                        tokens.add(Tok.Op("u-", unary = true))
                    }
                    expectValue = true
                    i++
                }
                c == '*' || c == '/' || c == '%' || c == '^' -> {
                    if (expectValue) throw IllegalArgumentException("Operator without value")
                    tokens.add(Tok.Op(c.toString()))
                    expectValue = true
                    i++
                }
                c == '(' -> {
                    tokens.add(Tok.Op("("))
                    expectValue = true
                    i++
                }
                c == ')' -> {
                    if (expectValue) throw IllegalArgumentException("Empty parentheses")
                    tokens.add(Tok.Op(")"))
                    expectValue = false
                    i++
                }
                else -> throw IllegalArgumentException("Unexpected character $c")
            }
        }
        if (tokens.isEmpty()) throw IllegalArgumentException("Empty expression")
        return tokens
    }

    private fun precedence(op: String): Int = when (op) {
        "u-" -> 4
        "^" -> 3
        "*", "/", "%" -> 2
        "+", "-" -> 1
        else -> 0
    }

    private fun evaluate(expr: String): Double {
        val tokens = tokenize(expr)
        val output = mutableListOf<Tok>()
        val ops = mutableListOf<Tok.Op>()
        for (tok in tokens) {
            when (tok) {
                is Tok.Num -> output.add(tok)
                is Tok.Op -> {
                    when (tok.symbol) {
                        "(" -> ops.add(tok)
                        ")" -> {
                            var found = false
                            while (ops.isNotEmpty()) {
                                val top = ops.removeAt(ops.lastIndex)
                                if (top.symbol == "(") {
                                    found = true
                                    break
                                }
                                output.add(top)
                            }
                            if (!found) throw IllegalArgumentException("Mismatched parentheses")
                        }
                        else -> {
                            val rightAssoc = tok.symbol == "^" || tok.unary
                            while (ops.isNotEmpty()) {
                                val top = ops.last()
                                if (top.symbol == "(") break
                                val pTop = precedence(top.symbol)
                                val pCur = precedence(tok.symbol)
                                if (if (rightAssoc) pTop > pCur else pTop >= pCur) {
                                    output.add(ops.removeAt(ops.lastIndex))
                                } else break
                            }
                            ops.add(tok)
                        }
                    }
                }
            }
        }
        while (ops.isNotEmpty()) {
            val top = ops.removeAt(ops.lastIndex)
            if (top.symbol == "(") throw IllegalArgumentException("Mismatched parentheses")
            output.add(top)
        }

        val stack = mutableListOf<Double>()
        fun pop(): Double {
            if (stack.isEmpty()) throw IllegalArgumentException("Bad expression")
            return stack.removeAt(stack.lastIndex)
        }
        for (tok in output) {
            when (tok) {
                is Tok.Num -> stack.add(tok.v)
                is Tok.Op -> {
                    if (tok.unary && tok.symbol == "u-") {
                        stack.add(-pop())
                    } else {
                        val b = pop()
                        val a = pop()
                        val r = when (tok.symbol) {
                            "+" -> a + b
                            "-" -> a - b
                            "*" -> a * b
                            "/" -> {
                                if (b == 0.0) throw IllegalArgumentException("Divide by zero")
                                a / b
                            }
                            "%" -> {
                                if (b == 0.0) throw IllegalArgumentException("Divide by zero")
                                a % b
                            }
                            "^" -> {
                                if (a == 0.0 && b < 0) throw IllegalArgumentException("Divide by zero")
                                a.pow(b)
                            }
                            else -> throw IllegalArgumentException("Unknown operator ${tok.symbol}")
                        }
                        stack.add(r)
                    }
                }
            }
        }
        if (stack.size != 1) throw IllegalArgumentException("Bad expression")
        return stack[0]
    }
}
