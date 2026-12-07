package com.yugahashimoto.andpilot.domain.privacy

enum class PiiType {
    CREDIT_CARD,
    MY_NUMBER,
    OTP_CODE,
    API_KEY,
    PASSWORD_KEYWORD,
    BANK_ACCOUNT,
}

data class PiiFinding(
    val type: PiiType,
    val matchedPreview: String,
    val startIndex: Int,
    val endIndex: Int,
)

data class PiiScanResult(
    val findings: List<PiiFinding>,
    val redactedText: String,
) {
    val hasFindings: Boolean
        get() = findings.isNotEmpty()
}

object PiiScanner {

    private data class CandidateMatch(
        val type: PiiType,
        val startIndex: Int,
        val endIndex: Int,
        val rawValue: String,
        val priority: Int,
    )

    private val creditCardRegex = Regex("""(?<!\d)\d(?:[ -]?\d){12,18}(?!\d)""")
    private val myNumberRegex = Regex("""(?<!\d)\d{4}[-\s]?\d{4}[-\s]?\d{4}(?!\d)""")

    private val apiKeyPatterns = listOf(
        Regex("""sk-(?:proj-|ant-|live_|test_)?[A-Za-z0-9_\-]{16,}"""),
        Regex("""sk_(?:live|test)_[A-Za-z0-9]{16,}"""),
        Regex("""gh[pou]_[A-Za-z0-9]{20,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""AIza[0-9A-Za-z_\-]{20,}"""),
        Regex("""AKIA[0-9A-Z]{16}"""),
        Regex("""xox[baprs]-[A-Za-z0-9\-]{10,}"""),
        Regex("""(?i)Bearer\s+[A-Za-z0-9\-._~+/]{8,}=*"""),
    )

    private val otpAfterKeywordRegex = Regex(
        """(?i)(?:otp|ワンタイム(?:パスワード|コード)?|認証コード|確認コード|セキュリティコード|ログインコード|smsコード|verification\s*code|auth(?:entication)?\s*code|passcode|security\s*code|2fa|mfa|二段階認証)\s*(?:は|[:：=]|is)?\s*([0-9]{4,8})(?!\d)""",
    )

    private val otpBeforeKeywordRegex = Regex(
        """(?i)(?<!\d)([0-9]{4,8})\s*(?:が|は)?\s*(?:認証コード|確認コード|ワンタイム|otp|is your (?:verification |auth(?:entication)? )?code)""",
    )

    private val seedPhraseRegex = Regex(
        """(?i)(?:seed\s*phrase|recovery\s*phrase|シードフレーズ|リカバリーフレーズ)\s*(?:は|[:：=]|is)?\s*([^\n。、;；]{8,160})""",
    )

    private val passwordKeywordRegex = Regex(
        """(?i)(?:password|passwd|(?<![a-z])pwd(?![a-z])|パスワード|暗証番号|(?<![a-z])pin(?:\s*code)?(?![a-z])|(?<![a-z])cvv(?![a-z])|(?<![a-z])cvc(?![a-z])|セキュリティ番号|秘密鍵|private\s*key)\s*(?:は|[:：=]|is)?\s*([^\s、。,;；\n]{3,64})""",
    )

    private val bankAccountRegex = Regex(
        """(?i)(?:口座番号|口座|普通|当座|貯蓄|account\s*(?:number|no\.?|#)|acct\.?)\s*(?:は|[:：=]|is)?\s*([0-9]{7,8})(?!\d)""",
    )

    fun scan(text: String): PiiScanResult {
        if (text.isEmpty()) {
            return PiiScanResult(findings = emptyList(), redactedText = text)
        }

        val candidates = mutableListOf<CandidateMatch>()

        // 1. API Keys (highest priority)
        for (pattern in apiKeyPatterns) {
            pattern.findAll(text).forEach { match ->
                candidates.add(
                    CandidateMatch(
                        type = PiiType.API_KEY,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        rawValue = match.value,
                        priority = 100,
                    ),
                )
            }
        }

        // 2. Credit Card Numbers (with Luhn verification)
        creditCardRegex.findAll(text).forEach { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) {
                candidates.add(
                    CandidateMatch(
                        type = PiiType.CREDIT_CARD,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        rawValue = match.value,
                        priority = 90,
                    ),
                )
            }
        }

        // 3. Seed Phrases & Password/PIN/CVV Keywords
        seedPhraseRegex.findAll(text).forEach { match ->
            val group = match.groups[1] ?: return@forEach
            val value = group.value.trim()
            if (value.isNotEmpty()) {
                val trimStart = group.range.first + (group.value.indexOf(value))
                candidates.add(
                    CandidateMatch(
                        type = PiiType.PASSWORD_KEYWORD,
                        startIndex = trimStart,
                        endIndex = trimStart + value.length,
                        rawValue = value,
                        priority = 85,
                    ),
                )
            }
        }

        passwordKeywordRegex.findAll(text).forEach { match ->
            val group = match.groups[1] ?: return@forEach
            candidates.add(
                CandidateMatch(
                    type = PiiType.PASSWORD_KEYWORD,
                    startIndex = group.range.first,
                    endIndex = group.range.last + 1,
                    rawValue = group.value,
                    priority = 80,
                ),
            )
        }

        // 4. My Number (12 digits)
        myNumberRegex.findAll(text).forEach { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length == 12) {
                candidates.add(
                    CandidateMatch(
                        type = PiiType.MY_NUMBER,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        rawValue = match.value,
                        priority = 70,
                    ),
                )
            }
        }

        // 5. Bank Account
        bankAccountRegex.findAll(text).forEach { match ->
            val group = match.groups[1] ?: return@forEach
            candidates.add(
                CandidateMatch(
                    type = PiiType.BANK_ACCOUNT,
                    startIndex = group.range.first,
                    endIndex = group.range.last + 1,
                    rawValue = group.value,
                    priority = 60,
                ),
            )
        }

        // 6. OTP / Verification Code
        otpAfterKeywordRegex.findAll(text).forEach { match ->
            val group = match.groups[1] ?: return@forEach
            candidates.add(
                CandidateMatch(
                    type = PiiType.OTP_CODE,
                    startIndex = group.range.first,
                    endIndex = group.range.last + 1,
                    rawValue = group.value,
                    priority = 50,
                ),
            )
        }

        otpBeforeKeywordRegex.findAll(text).forEach { match ->
            val group = match.groups[1] ?: return@forEach
            candidates.add(
                CandidateMatch(
                    type = PiiType.OTP_CODE,
                    startIndex = group.range.first,
                    endIndex = group.range.last + 1,
                    rawValue = group.value,
                    priority = 50,
                ),
            )
        }

        if (candidates.isEmpty()) {
            return PiiScanResult(findings = emptyList(), redactedText = text)
        }

        val resolved = resolveOverlaps(candidates)
        val findings = resolved.map { match ->
            PiiFinding(
                type = match.type,
                matchedPreview = maskPreview(match.rawValue),
                startIndex = match.startIndex,
                endIndex = match.endIndex,
            )
        }

        val redacted = buildString {
            var cursor = 0
            for (finding in findings) {
                if (finding.startIndex > cursor) {
                    append(text, cursor, finding.startIndex)
                }
                append("[REDACTED:${finding.type.name}]")
                cursor = finding.endIndex
            }
            if (cursor < text.length) {
                append(text, cursor, text.length)
            }
        }

        return PiiScanResult(findings = findings, redactedText = redacted)
    }

    internal fun passesLuhn(digits: String): Boolean {
        if (digits.length !in 13..19 || !digits.all { it.isDigit() }) return false
        if (digits.all { it == '0' }) return false
        var sum = 0
        var doubleDigit = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (doubleDigit) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleDigit = !doubleDigit
        }
        return sum % 10 == 0
    }

    private fun resolveOverlaps(candidates: List<CandidateMatch>): List<CandidateMatch> {
        val sortedByPriority = candidates.sortedWith(
            compareByDescending<CandidateMatch> { it.priority }
                .thenByDescending { it.endIndex - it.startIndex }
                .thenBy { it.startIndex },
        )
        val accepted = mutableListOf<CandidateMatch>()
        for (candidate in sortedByPriority) {
            val overlaps = accepted.any { existing ->
                candidate.startIndex < existing.endIndex && existing.startIndex < candidate.endIndex
            }
            if (!overlaps) {
                accepted.add(candidate)
            }
        }
        return accepted.sortedBy { it.startIndex }
    }

    private fun maskPreview(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.length <= 4 -> "***"
            trimmed.length <= 8 -> "${trimmed.take(1)}***${trimmed.takeLast(1)}"
            else -> "${trimmed.take(2)}***${trimmed.takeLast(2)}"
        }
    }
}
