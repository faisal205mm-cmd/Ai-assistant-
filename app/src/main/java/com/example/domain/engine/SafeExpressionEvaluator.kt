package com.example.domain.engine

import java.text.DecimalFormat
import kotlin.math.abs
import kotlin.math.pow

/**
 * Safe recursive-descent arithmetic and percentage evaluator.
 * Strictly validates input and never executes arbitrary code.
 */
object SafeExpressionEvaluator {
    private val formatter = DecimalFormat("#,##0.######")

    data class CalcResult(
        val value: Double,
        val formatted: String,
        val normalizedExpression: String
    )

    fun evaluate(rawInput: String): Result<CalcResult> {
        val cleaned = LanguageDetector.normalizeBanglaDigits(rawInput)
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("–", "-")
            .replace(",", "")
            .trim()

        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("Please enter a math expression."))
        }

        // Pattern: "15% of 200" or "15 percent of 200"
        Regex("^\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s*(?:of|এর)\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*$", RegexOption.IGNORE_CASE)
            .matchEntire(cleaned)?.let { m ->
                val pct = m.groupValues[1].toDouble()
                val base = m.groupValues[2].toDouble()
                val res = (pct / 100.0) * base
                return Result.success(CalcResult(res, format(res), "$pct% of $base"))
            }

        // Pattern: "200 + 15%" or "200 - 15%"
        Regex("^\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*([+-])\\s*(\\d+(?:\\.\\d+)?)\\s*%\\s*$")
            .matchEntire(cleaned)?.let { m ->
                val base = m.groupValues[1].toDouble()
                val op = m.groupValues[2]
                val pct = m.groupValues[3].toDouble()
                val delta = base * (pct / 100.0)
                val res = if (op == "+") base + delta else base - delta
                return Result.success(CalcResult(res, format(res), "$base $op $pct%"))
            }

        val expr = cleaned.replace(" ", "")
        // Whitelist strictly safe mathematical characters only
        if (!expr.all { it.isDigit() || it in "+-*/().^%" }) {
            return Result.failure(
                IllegalArgumentException("Invalid characters in expression. Allowed: numbers, +, -, *, /, ^, %, ( ).")
            )
        }

        return try {
            val parser = Parser(expr)
            val result = parser.parseExpression()
            if (parser.pos < expr.length) {
                Result.failure(IllegalArgumentException("Unexpected token near '${expr.substring(parser.pos)}'."))
            } else if (result.isNaN() || result.isInfinite()) {
                Result.failure(IllegalArgumentException("Calculation error: division by zero or overflow."))
            } else {
                Result.success(CalcResult(result, format(result), cleaned))
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException(e.message ?: "Invalid math expression."))
        }
    }

    fun calculateDiscount(price: Double, discountPercent: Double): Result<String> {
        if (price < 0 || discountPercent < 0 || discountPercent > 100) {
            return Result.failure(IllegalArgumentException("Price must be >= 0 and discount between 0% and 100%."))
        }
        val saved = price * (discountPercent / 100.0)
        val finalPrice = price - saved
        return Result.success("Original: ${format(price)} | Saved: ${format(saved)} (${format(discountPercent)}%) | Final: ${format(finalPrice)}")
    }

    fun calculateSimpleInterest(principal: Double, annualRatePercent: Double, years: Double): Result<String> {
        if (principal < 0 || annualRatePercent < 0 || years < 0) {
            return Result.failure(IllegalArgumentException("Principal, rate, and years must be non-negative."))
        }
        val interest = principal * (annualRatePercent / 100.0) * years
        val total = principal + interest
        return Result.success("Interest: ${format(interest)} | Total Amount: ${format(total)}")
    }

    fun calculateCompoundInterest(principal: Double, annualRatePercent: Double, years: Double, compoundsPerYear: Int = 12): Result<String> {
        if (principal < 0 || annualRatePercent < 0 || years < 0 || compoundsPerYear <= 0) {
            return Result.failure(IllegalArgumentException("Inputs must be valid positive values."))
        }
        val total = principal * (1.0 + (annualRatePercent / 100.0) / compoundsPerYear).pow(compoundsPerYear * years)
        val interest = total - principal
        return Result.success("Compound Interest: ${format(interest)} | Final Balance: ${format(total)}")
    }

    fun calculateMonthlyEmi(principal: Double, annualRatePercent: Double, months: Int): Result<String> {
        if (principal <= 0 || months <= 0 || annualRatePercent < 0) {
            return Result.failure(IllegalArgumentException("Loan amount and months must be > 0, rate >= 0."))
        }
        val monthlyRate = (annualRatePercent / 100.0) / 12.0
        val emi = if (monthlyRate == 0.0) {
            principal / months
        } else {
            val factor = (1.0 + monthlyRate).pow(months)
            principal * monthlyRate * factor / (factor - 1.0)
        }
        val totalPayment = emi * months
        val totalInterest = totalPayment - principal
        return Result.success("Monthly EMI: ${format(emi)} | Total Interest: ${format(totalInterest)} | Total Paid: ${format(totalPayment)}")
    }

    private fun format(value: Double): String {
        val clean = if (abs(value) < 1e-12) 0.0 else value
        return formatter.format(clean)
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun parseExpression(): Double {
            var x = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += parseTerm() }
                    '-' -> { pos++; x -= parseTerm() }
                    else -> break
                }
            }
            return x
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parseFactor() }
                    '/' -> {
                        pos++
                        val denom = parseFactor()
                        if (denom == 0.0) throw ArithmeticException("Cannot divide by zero.")
                        x /= denom
                    }
                    else -> break
                }
            }
            return x
        }

        private fun parseFactor(): Double {
            if (pos < s.length && s[pos] == '+') { pos++; return parseFactor() }
            if (pos < s.length && s[pos] == '-') { pos++; return -parseFactor() }
            var x = parsePrimary()
            if (pos < s.length && s[pos] == '%') {
                pos++
                x /= 100.0
            }
            if (pos < s.length && s[pos] == '^') {
                pos++
                x = x.pow(parseFactor())
            }
            return x
        }

        private fun parsePrimary(): Double {
            if (pos >= s.length) throw IllegalArgumentException("Incomplete expression.")
            if (s[pos] == '(') {
                pos++
                val x = parseExpression()
                if (pos >= s.length || s[pos] != ')') {
                    throw IllegalArgumentException("Missing closing parenthesis ')'.")
                }
                pos++
                return x
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("Expected number at position $pos.")
            return s.substring(start, pos).toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid number '${s.substring(start, pos)}'.")
        }
    }
}
