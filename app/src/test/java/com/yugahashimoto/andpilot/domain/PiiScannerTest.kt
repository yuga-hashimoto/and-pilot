package com.yugahashimoto.andpilot.domain.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiScannerTest {

    @Test
    fun scan_emptyOrCleanText_returnsNoFindings() {
        val empty = PiiScanner.scan("")
        assertFalse(empty.hasFindings)
        assertEquals("", empty.redactedText)

        val clean = PiiScanner.scan("明日の会議は2026年12月8日 10:00からです。参加費は1980円です。")
        assertFalse(clean.hasFindings)
        assertEquals("明日の会議は2026年12月8日 10:00からです。参加費は1980円です。", clean.redactedText)
    }

    @Test
    fun scan_creditCard_verifiesLuhnAndRejectsInvalidNumbers() {
        // 4111-1111-1111-1111 passes Luhn; 4111-1111-1111-1112 fails Luhn
        val valid = PiiScanner.scan("カード番号は 4111-1111-1111-1111 です")
        assertTrue(valid.hasFindings)
        assertEquals(1, valid.findings.size)
        assertEquals(PiiType.CREDIT_CARD, valid.findings[0].type)
        assertEquals("カード番号は [REDACTED:CREDIT_CARD] です", valid.redactedText)
        assertFalse(valid.findings[0].matchedPreview.contains("1111-1111-1111"))

        val spaceDelimited = PiiScanner.scan("Card: 4532 0151 1283 0366")
        assertTrue(spaceDelimited.hasFindings)
        assertEquals(PiiType.CREDIT_CARD, spaceDelimited.findings[0].type)
        assertEquals("Card: [REDACTED:CREDIT_CARD]", spaceDelimited.redactedText)

        val invalidLuhn = PiiScanner.scan("無効な番号 4111-1111-1111-1112 と 0000-0000-0000-0000")
        assertFalse(invalidLuhn.findings.any { it.type == PiiType.CREDIT_CARD })
    }

    @Test
    fun scan_myNumber_detects12DigitsWithOrWithoutSeparators() {
        val hyphen = PiiScanner.scan("マイナンバー: 1234-5678-9012")
        assertTrue(hyphen.hasFindings)
        assertEquals(PiiType.MY_NUMBER, hyphen.findings.single().type)
        assertEquals("マイナンバー: [REDACTED:MY_NUMBER]", hyphen.redactedText)

        val plain = PiiScanner.scan("個人番号は 987654321012 です")
        assertTrue(plain.hasFindings)
        assertEquals(PiiType.MY_NUMBER, plain.findings.single().type)
        assertEquals("個人番号は [REDACTED:MY_NUMBER] です", plain.redactedText)
    }

    @Test
    fun scan_otpCodes_detectsJapaneseAndEnglishContextOnly() {
        val jp1 = PiiScanner.scan("認証コードは 482910 です")
        assertEquals(PiiType.OTP_CODE, jp1.findings.single().type)
        assertEquals("認証コードは [REDACTED:OTP_CODE] です", jp1.redactedText)

        val jp2 = PiiScanner.scan("654321 が確認コードです")
        assertEquals(PiiType.OTP_CODE, jp2.findings.single().type)
        assertEquals("[REDACTED:OTP_CODE] が確認コードです", jp2.redactedText)

        val en1 = PiiScanner.scan("Your verification code is 839201.")
        assertEquals(PiiType.OTP_CODE, en1.findings.single().type)
        assertEquals("Your verification code is [REDACTED:OTP_CODE].", en1.redactedText)

        val en2 = PiiScanner.scan("OTP: 1234")
        assertEquals(PiiType.OTP_CODE, en2.findings.single().type)
        assertEquals("OTP: [REDACTED:OTP_CODE]", en2.redactedText)
    }

    @Test
    fun scan_apiKeys_detectsCommonProvidersAndBearerTokens() {
        val input = """
            openai=sk-proj-AbCdEfGhIjKlMnOpQrStUvWxYz123456
            github=ghp_1234567890abcdefABCDEF1234567890abcd
            google=AIzaSyA1234567890abcdefghijklmnopqr
            auth=Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def
        """.trimIndent()

        val result = PiiScanner.scan(input)
        assertEquals(4, result.findings.size)
        assertTrue(result.findings.all { it.type == PiiType.API_KEY })
        assertFalse(result.redactedText.contains("sk-proj-"))
        assertFalse(result.redactedText.contains("ghp_"))
        assertFalse(result.redactedText.contains("AIzaSy"))
        assertFalse(result.redactedText.contains("eyJhbGci"))
        assertTrue(result.redactedText.contains("[REDACTED:API_KEY]"))
    }

    @Test
    fun scan_passwordCvvAndSeedPhraseKeywords_redactValues() {
        val input = """
            password: SuperSecret99!
            暗証番号: 9876
            CVV: 412
            seed phrase: apple banana cherry dog elephant frog
        """.trimIndent()

        val result = PiiScanner.scan(input)
        assertEquals(4, result.findings.size)
        assertTrue(result.findings.all { it.type == PiiType.PASSWORD_KEYWORD })
        assertFalse(result.redactedText.contains("SuperSecret99!"))
        assertFalse(result.redactedText.contains("9876"))
        assertFalse(result.redactedText.contains("412"))
        assertFalse(result.redactedText.contains("apple banana"))
    }

    @Test
    fun scan_bankAccount_detectsJapaneseAndEnglishPatterns() {
        val jp = PiiScanner.scan("口座番号: 1234567 に振込してください")
        assertEquals(PiiType.BANK_ACCOUNT, jp.findings.single().type)
        assertEquals("口座番号: [REDACTED:BANK_ACCOUNT] に振込してください", jp.redactedText)

        val en = PiiScanner.scan("Account No: 76543210")
        assertEquals(PiiType.BANK_ACCOUNT, en.findings.single().type)
        assertEquals("Account No: [REDACTED:BANK_ACCOUNT]", en.redactedText)
    }

    @Test
    fun scan_mixedPiiTypes_returnsSortedNonOverlappingFindings() {
        val input = "API sk-1234567890abcdefghij / カード 4111-1111-1111-1111 / OTP: 556677 / 口座番号 7654321"
        val result = PiiScanner.scan(input)

        assertEquals(4, result.findings.size)
        assertEquals(
            listOf(PiiType.API_KEY, PiiType.CREDIT_CARD, PiiType.OTP_CODE, PiiType.BANK_ACCOUNT),
            result.findings.map { it.type },
        )
        for (i in 0 until result.findings.size - 1) {
            assertTrue(result.findings[i].endIndex <= result.findings[i + 1].startIndex)
        }
        assertFalse(result.redactedText.contains("4111-1111-1111-1111"))
        assertFalse(result.redactedText.contains("556677"))
        assertFalse(result.redactedText.contains("7654321"))
    }
}
