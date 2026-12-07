package com.yugahashimoto.andpilot.domain.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowJsonParserTest {

    @Test
    fun parse_validJsonWithUnknownKeys_succeedsAndAppliesDefaults() {
        val raw = """
            {
              "id": "wf-1",
              "name": "テストワークフロー",
              "unknownTopLevelField": "ignored",
              "steps": [
                {
                  "id": "s1",
                  "action": "OPEN_APP",
                  "label": "設定を開く",
                  "packageName": "com.android.settings",
                  "extraNested": 123
                }
              ]
            }
        """.trimIndent()

        val result = WorkflowJsonParser.parse(raw)
        assertTrue(result.isSuccess)

        val workflow = result.getOrThrow()
        assertEquals(1, workflow.schemaVersion)
        assertEquals("wf-1", workflow.id)
        assertEquals("テストワークフロー", workflow.name)
        assertEquals("", workflow.description)
        assertEquals(TriggerType.MANUAL, workflow.trigger.type)
        assertEquals(1, workflow.steps.size)
        assertEquals(StepAction.OPEN_APP, workflow.steps[0].action)
        assertEquals(500L, workflow.steps[0].delayMs)
        assertEquals(3000L, workflow.steps[0].timeoutMs)
        assertEquals(RiskCategory.LOW, workflow.steps[0].risk)
        assertTrue(workflow.steps[0].enabled)
    }

    @Test
    fun encode_and_parse_roundTripPreservesAllFieldsAndPrettyPrints() {
        val original = AutomationWorkflow(
            schemaVersion = 1,
            id = "wf-roundtrip",
            name = "ラウンドトリップ",
            description = "全フィールド検証",
            steps = listOf(
                WorkflowStep(
                    id = "s1",
                    action = StepAction.TAP_COORDINATES,
                    label = "座標タップ",
                    x = 540,
                    y = 1200,
                    delayMs = 250L,
                    timeoutMs = 5000L,
                    risk = RiskCategory.CHANGE,
                    enabled = true,
                ),
                WorkflowStep(
                    id = "s2",
                    action = StepAction.SCROLL,
                    label = "下にスクロール",
                    direction = ScrollDirection.DOWN,
                    selector = UiSelector(text = "一覧", viewId = "id/list", index = 2),
                    enabled = false,
                ),
            ),
            trigger = WorkflowTrigger(
                type = TriggerType.DAILY,
                hourOfDay = 8,
                minute = 15,
                daysOfWeek = listOf(1, 2, 3, 4, 5),
            ),
            approvedByUser = false,
            approvedHash = null,
            createdAtEpochMs = 1_733_500_000_000L,
        )

        val encoded = WorkflowJsonParser.encode(original)
        assertTrue("Expected pretty-printed multiline JSON", encoded.contains("\n"))

        val decoded = WorkflowJsonParser.parse(encoded).getOrThrow()
        assertEquals(original, decoded)
    }

    @Test
    fun parse_invalidInputs_returnFailure() {
        assertTrue(WorkflowJsonParser.parse("").isFailure)
        assertTrue(WorkflowJsonParser.parse("   \n\t  ").isFailure)
        assertTrue(WorkflowJsonParser.parse("{ invalid json").isFailure)
        assertTrue(WorkflowJsonParser.parse("""{"id":"only-id"}""").isFailure)
        assertTrue(
            WorkflowJsonParser.parse(
                """{"id":"wf","name":"bad enum","steps":[{"id":"1","action":"UNKNOWN_ACTION","label":"x"}]}""",
            ).isFailure,
        )
    }

    @Test
    fun extractFromMarkdown_extractsMultipleValidBlocksAndSkipsInvalidOnes() {
        val markdown = """
            こちらが提案するワークフローです。

            ```json
            {
              "id": "wf-a",
              "name": "ワークフローA",
              "steps": [
                {"id": "1", "action": "PRESS_HOME", "label": "ホームへ"}
              ]
            }
            ```

            壊れたブロックは無視されます:
            ```json
            { "not_a_workflow": true }
            ```

            大文字タグと配列形式にも対応:
            ```JSON
            [
              {
                "id": "wf-b",
                "name": "ワークフローB",
                "steps": [
                  {"id": "1", "action": "OPEN_URL", "label": "サイトを開く", "inputText": "https://example.com"}
                ]
              },
              {
                "id": "wf-c",
                "name": "ワークフローC",
                "steps": []
              }
            ]
            ```
        """.trimIndent()

        val extracted = WorkflowJsonParser.extractFromMarkdown(markdown)
        assertEquals(3, extracted.size)
        assertEquals(listOf("wf-a", "wf-b", "wf-c"), extracted.map { it.id })
    }

    @Test
    fun extractFromMarkdown_returnsEmptyListWhenNoJsonBlocks() {
        assertTrue(WorkflowJsonParser.extractFromMarkdown("").isEmpty())
        assertTrue(WorkflowJsonParser.extractFromMarkdown("普通のテキストだけです。").isEmpty())
        assertTrue(WorkflowJsonParser.extractFromMarkdown("```kotlin\nval x = 1\n```").isEmpty())
    }

    @Test
    fun parse_invalidatesForgedApprovalAndHash() {
        val base = AutomationWorkflow(
            id = "wf-forged",
            name = "偽造テスト",
            steps = listOf(
                WorkflowStep(id = "s1", action = StepAction.PRESS_HOME, label = "ホーム"),
            ),
        )
        val approved = WorkflowApprovalHash.approve(base)
        assertTrue(WorkflowApprovalHash.isApproved(approved))

        val encoded = WorkflowJsonParser.encode(approved)
        val parsed = WorkflowJsonParser.parse(encoded).getOrThrow()

        assertFalse(parsed.approvedByUser)
        assertNull(parsed.approvedHash)
        assertFalse(WorkflowApprovalHash.isApproved(parsed))
    }

    @Test
    fun extractFromMarkdown_invalidatesForgedApprovalInSingleAndArrayBlocks() {
        val wf1 = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-md-1",
                name = "単体ブロック",
                steps = listOf(WorkflowStep(id = "s1", action = StepAction.PRESS_HOME, label = "ホーム")),
            ),
        )
        val wf2 = WorkflowApprovalHash.approve(
            AutomationWorkflow(
                id = "wf-md-2",
                name = "配列ブロック",
                steps = listOf(WorkflowStep(id = "s1", action = StepAction.PRESS_BACK, label = "戻る")),
            ),
        )

        val markdown = """
            ```json
            ${WorkflowJsonParser.encode(wf1)}
            ```
            ```json
            [${WorkflowJsonParser.encode(wf2)}]
            ```
        """.trimIndent()

        val extracted = WorkflowJsonParser.extractFromMarkdown(markdown)
        assertEquals(2, extracted.size)
        extracted.forEach { wf ->
            assertFalse("Expected approvedByUser=false for ${wf.id}", wf.approvedByUser)
            assertNull("Expected approvedHash=null for ${wf.id}", wf.approvedHash)
            assertFalse("Expected isApproved=false for ${wf.id}", WorkflowApprovalHash.isApproved(wf))
        }
    }
}
