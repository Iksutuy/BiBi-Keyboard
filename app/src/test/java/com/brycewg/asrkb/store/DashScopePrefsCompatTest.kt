package com.brycewg.asrkb.store

import org.junit.Assert.assertEquals
import org.junit.Test

class DashScopePrefsCompatTest {
    @Test
    fun normalizeDashAsrModelKeepsQwen3FlashIds() {
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_FLASH,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash")
        )
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_REALTIME,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash-realtime")
        )
    }

    @Test
    fun normalizeDashAsrModelMapsVersionedQwen3RealtimeId() {
        assertEquals(
            Prefs.DASH_MODEL_QWEN3_REALTIME,
            DashScopePrefsCompat.normalizeDashAsrModel("qwen3-asr-flash-realtime-2026-02-10")
        )
    }

    @Test
    fun normalizeDashAsrModelKeepsFunAsrFlashVersionedId() {
        assertEquals(
            "fun-asr-flash-2026-06-15",
            DashScopePrefsCompat.normalizeDashAsrModel(Prefs.DASH_MODEL_FUN_ASR_FLASH)
        )
    }

    @Test
    fun dashLanguagesKeepAtMostFourDistinctHints() {
        assertEquals(
            listOf("zh", "en", "ja", "de"),
            DashScopePrefsCompat.parseDashLanguages(" zh, en,zh, ja, de, fr ")
        )
        assertEquals(
            "zh,en,ja,de",
            DashScopePrefsCompat.serializeDashLanguages(listOf(" zh ", "en,ja", "zh", "de", "fr"))
        )
    }

    @Test
    fun normalizeDashRegionPreservesQwenRegions() {
        assertEquals("cn", DashScopePrefsCompat.normalizeDashRegion("cn"))
        assertEquals("intl", DashScopePrefsCompat.normalizeDashRegion("intl"))
        assertEquals("qianwen_cn", DashScopePrefsCompat.normalizeDashRegion(" qianwen_cn "))
        assertEquals("qianwen_intl", DashScopePrefsCompat.normalizeDashRegion("qianwen_intl"))
        assertEquals("custom", DashScopePrefsCompat.normalizeDashRegion("custom"))
        assertEquals("cn", DashScopePrefsCompat.normalizeDashRegion("unexpected"))
    }

    @Test
    fun dashHttpOriginDefaultsToBailianAndKeepsQwenMaaS() {
        assertEquals(
            "https://dashscope.aliyuncs.com/api/v1",
            DashScopePrefsCompat.getDashHttpBaseUrl("cn")
        )
        assertEquals(
            "https://dashscope-intl.aliyuncs.com/api/v1",
            DashScopePrefsCompat.getDashHttpBaseUrl("intl")
        )
        assertEquals(
            "https://maas.qianwenaiapi.com/api/v1",
            DashScopePrefsCompat.getDashHttpBaseUrl("qianwen_cn")
        )
        assertEquals(
            "https://maas.qwencloudapi.com/api/v1",
            DashScopePrefsCompat.getDashHttpBaseUrl("qianwen_intl")
        )
        assertEquals(
            "http://127.0.0.1:8080/api/v1",
            DashScopePrefsCompat.getDashHttpBaseUrl("custom", "http://127.0.0.1:8080/path")
        )
    }
}
