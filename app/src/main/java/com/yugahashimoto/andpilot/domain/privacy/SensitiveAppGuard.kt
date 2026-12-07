package com.yugahashimoto.andpilot.domain.privacy

object SensitiveAppGuard {

    val defaultBlockedPackages: Set<String> = setOf(
        // 日本の主要決済・ウォレット
        "jp.ne.paypay.android.app", // PayPay
        "jp.co.rakuten.pay", // 楽天ペイ
        "com.nttdocomo.dpayment", // d払い
        "jp.auone.wallet", // au PAY
        "com.google.android.apps.walletnfcrel", // Google Wallet
        // 日本の主要銀行
        "jp.co.rakuten_bank.rakutenbank", // 楽天銀行
        "jp.co.smbc.direct", // 三井住友銀行
        "jp.mufg.bk.applisp.app", // 三菱UFJ銀行
        "jp.co.mizuhobank.mb", // みずほ銀行
        "jp.japanpost.jp_bank.YuchoTsuuchoApp", // ゆうちょ通帳
        "jp.japanpost.jp_bank.YuchoNinshoApp", // ゆうちょ認証
        "jp.co.netbk", // 住信SBIネット銀行
        // 日本の主要証券
        "jp.co.rakuten_sec.ispeed", // 楽天証券 iSPEED
        "jp.co.sbisec.android.app", // SBI証券
        // パスワードマネージャー
        "com.onepassword.android", // 1Password
        "com.agilebits.onepassword", // 1Password (legacy)
        "com.x8bit.bitwarden", // Bitwarden
        "com.kunzisoft.keepass.free", // KeePassDX
        "com.kunzisoft.keepass.libre", // KeePassDX Libre
        // 認証アプリ (2FA / OTP)
        "com.google.android.apps.authenticator2", // Google Authenticator
        "com.azure.authenticator", // Microsoft Authenticator
        "com.authy.authy", // Authy
        // 公的個人認証
        "jp.go.cas.mpa", // マイナポータル
    )

    private val normalizedDefaultBlocked: Set<String> =
        defaultBlockedPackages.map { it.lowercase() }.toSet()

    private val passwordSubstringKeywords = listOf(
        "password",
        "passwd",
        "passcode",
        "passphrase",
        "secret",
        "パスワード",
        "暗証番号",
        "秘密鍵",
        "認証コード",
        "セキュリティコード",
        "ワンタイム",
        "シードフレーズ",
    )

    private val passwordBoundedRegex = Regex(
        """(?i)(?<![a-z])(?:pwd|pin|cvv|cvc|otp|totp)(?![a-z])""",
    )

    fun isBlocked(
        packageName: String?,
        customBlocked: Set<String> = emptySet(),
        isSecureFlagSet: Boolean = false,
    ): Boolean {
        if (isSecureFlagSet) return true
        val normalized = packageName?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return false
        if (normalized in normalizedDefaultBlocked) return true
        return customBlocked.any { it.trim().lowercase() == normalized }
    }

    fun isPasswordNode(
        isPassword: Boolean = false,
        text: String? = null,
        hint: String? = null,
        viewId: String? = null,
    ): Boolean {
        if (isPassword) return true
        val combined = listOfNotNull(text, hint, viewId)
            .joinToString(separator = " ")
            .lowercase()
        if (combined.isBlank()) return false
        if (passwordSubstringKeywords.any { combined.contains(it) }) return true
        return passwordBoundedRegex.containsMatchIn(combined)
    }
}
