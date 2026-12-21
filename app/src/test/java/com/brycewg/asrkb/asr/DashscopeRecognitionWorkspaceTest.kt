package com.brycewg.asrkb.asr

import com.brycewg.asrkb.store.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 回归测试：DashScope Recognition 参数必须携带 Workspace ID，
 * 且连接复用键必须区分不同 Workspace，避免跨工作空间复用连接。
 */
class DashscopeRecognitionWorkspaceTest {
    @Test
    fun recognitionParamCarriesWorkspaceAndTrimmedKey() {
        val param = buildDashRecognitionParam(
            model = Prefs.DASH_MODEL_QWEN_AUDIO_31_REALTIME,
            apiKey = "  sk-test\n",
            sampleRate = 16_000,
            languages = listOf("zh"),
            keepDialect = true,
            workspaceId = " ws-123 "
        )

        assertEquals("sk-test", param.apiKey)
        assertEquals("ws-123", param.workspace)
        assertEquals(Prefs.DASH_MODEL_QWEN_AUDIO_31_REALTIME, param.model)
        assertEquals(true, param.parameters["keep_dialect"])
    }

    @Test
    fun recognitionParamOmitsBlankWorkspace() {
        val param = buildDashRecognitionParam(
            model = Prefs.DASH_MODEL_QWEN_AUDIO_31_REALTIME,
            apiKey = "sk-test",
            sampleRate = 16_000,
            languages = listOf("zh"),
            workspaceId = "   \n"
        )

        assertTrue(param.workspace.isNullOrEmpty())
    }

    @Test
    fun reuseKeySeparatesWorkspaces() {
        val a = DashscopeRecognitionReuseKey(
            wsUrl = "wss://dashscope.aliyuncs.com/api-ws/v1/inference",
            apiKey = "sk-test",
            model = Prefs.DASH_MODEL_QWEN_AUDIO_31_REALTIME,
            sampleRate = 16_000,
            workspaceId = "ws-a"
        )
        val b = a.copy(workspaceId = "ws-b")
        val c = a.copy(sampleRate = 8_000)

        assertNotEquals(a, b)
        assertNotEquals(a, c)
        assertEquals(a, a.copy())
    }
}
