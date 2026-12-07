package com.yugahashimoto.andpilot.domain.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPrivacyClassifierTest {

    @Test
    fun classify_localAndLoopbackModels_areTierA() {
        val localIds = listOf(
            "ollama/qwen2.5:7b",
            "OLLAMA/Llama3.2",
            "local/gemma-2b",
            "http://127.0.0.1:11434/llama3",
            "http://localhost:8080/v1/chat",
            "lmstudio/mistral-7b",
        )

        for (id in localIds) {
            val info = ModelPrivacyClassifier.classify(id)
            assertEquals("Expected Tier A for $id", PrivacyTier.TIER_A_LOCAL_OR_ZDR, info.tier)
            assertFalse("Expected not free for $id", info.isFreeModel)
            assertFalse("Expected no training for $id", info.mayTrainOnData)
            assertEquals("", info.warningMessage)
        }
    }

    @Test
    fun classify_commercialNonFreeModels_areTierB() {
        val commercialIds = listOf(
            "openai/gpt-4.1-mini",
            "OpenAI/gpt-4o",
            "anthropic/claude-sonnet-4-5",
            "google/gemini-2.5-flash",
            "google/gemini-2.5-pro",
        )

        for (id in commercialIds) {
            val info = ModelPrivacyClassifier.classify(id)
            assertEquals("Expected Tier B for $id", PrivacyTier.TIER_B_COMMERCIAL_API, info.tier)
            assertFalse(info.isFreeModel)
            assertFalse(info.mayTrainOnData)
            assertTrue(info.warningMessage.isNotBlank())
        }
    }

    @Test
    fun classify_freeAndTrainingModels_areTierCWithClearWarning() {
        val freeIds = listOf(
            "opencode/big-pickle",
            "OPENCODE/BIG-PICKLE",
            "google/gemini-2.5-flash:free",
            "openai/gpt-4o-free",
            "meta-llama/llama-3.3-70b:free",
            "openrouter/contributor-preview",
            "acme/model-alpha-1",
            "acme/stealth-sonnet",
        )

        for (id in freeIds) {
            val info = ModelPrivacyClassifier.classify(id)
            assertEquals("Expected Tier C for $id", PrivacyTier.TIER_C_FREE_OR_TRAINING, info.tier)
            assertTrue("Expected isFreeModel=true for $id", info.isFreeModel)
            assertTrue("Expected mayTrainOnData=true for $id", info.mayTrainOnData)
            assertTrue(
                "Warning should mention training risk for $id",
                info.warningMessage.contains("学習"),
            )
        }
    }

    @Test
    fun classify_unclassifiedOrBlankModels_defaultToTierC() {
        val unknownIds = listOf(
            "unknown-provider/mystery-model",
            "custom-endpoint",
            "",
            "   ",
        )

        for (id in unknownIds) {
            val info = ModelPrivacyClassifier.classify(id)
            assertEquals("Expected Tier C for '$id'", PrivacyTier.TIER_C_FREE_OR_TRAINING, info.tier)
            assertFalse(info.isFreeModel)
            assertTrue(info.mayTrainOnData)
            assertTrue(info.warningMessage.isNotBlank())
        }
    }

    @Test
    fun defaultCatalog_containsAllThreeTiersAndUsesDisplayNames() {
        val catalog = ModelPrivacyClassifier.defaultCatalog()
        assertTrue(catalog.isNotEmpty())
        val tiers = catalog.map { it.tier }.toSet()
        assertTrue(PrivacyTier.TIER_A_LOCAL_OR_ZDR in tiers)
        assertTrue(PrivacyTier.TIER_B_COMMERCIAL_API in tiers)
        assertTrue(PrivacyTier.TIER_C_FREE_OR_TRAINING in tiers)
        assertTrue(catalog.all { it.displayName.isNotBlank() })
        assertTrue(catalog.any { it.modelId == "opencode/big-pickle" && it.tier == PrivacyTier.TIER_C_FREE_OR_TRAINING })
    }

    @Test
    fun classify_freeModelContainingLocalhost_isTierCNotTierA() {
        val info = ModelPrivacyClassifier.classify("openrouter/localhost-model:free")
        assertEquals(PrivacyTier.TIER_C_FREE_OR_TRAINING, info.tier)
        assertTrue(info.isFreeModel)
        assertTrue(info.mayTrainOnData)
        assertTrue(info.warningMessage.isNotBlank())
    }

    @Test
    fun classify_spoofedLocalHostnamesAndFreeLocalModels_areNotTierA() {
        val nonLocalIds = listOf(
            "openrouter/localhost-model",
            "provider/127.0.0.1-proxy",
            "http://localhost.evil.com/v1/chat",
            "http://127.0.0.1.attacker.example/v1",
            "ollama/local-model:free",
        )
        for (id in nonLocalIds) {
            val info = ModelPrivacyClassifier.classify(id)
            assertEquals("Expected Tier C for $id", PrivacyTier.TIER_C_FREE_OR_TRAINING, info.tier)
            assertTrue("Expected mayTrainOnData=true for $id", info.mayTrainOnData)
        }
    }
}
