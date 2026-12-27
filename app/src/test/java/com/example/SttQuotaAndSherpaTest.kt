package com.example

import com.example.speech.ChineseNumberItn
import com.example.speech.SherpaOnnxManager
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttTranscribeResult
import com.example.speech.VoiceLanguageMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SttQuotaAndSherpaTest {

    @Test
    fun sttModes_onlyContainLocalEngines() {
        assertEquals(listOf(SttMode.SHERPA_LOCAL, SttMode.SYSTEM_NATIVE), SttMode.entries)
    }

    @Test
    fun sttAudioUtils_cleansSenseVoiceTagsAndBuildsValidWav() {
        val samples = ShortArray(1600) { idx -> if (idx % 2 == 0) 2000 else -2000 }
        val wav = SttAudioUtils.pcm16ToWav(samples, sampleRate = 16000)
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('I'.code.toByte(), wav[1])
        assertEquals('W'.code.toByte(), wav[8])
        assertEquals(44 + samples.size * 2, wav.size)

        val floats = SttAudioUtils.pcm16ToFloatArray(samples)
        assertEquals(samples.size, floats.size)
        assertTrue(SttAudioUtils.computeRmsDb(samples) > 0f)

        val cleaned = SttAudioUtils.cleanTranscript("<|zh|><|NEUTRAL|><|Speech|>你好，请问这是什么植物？")
        assertEquals("你好，请问这是什么植物？", cleaned)
    }

    @Test
    fun coordinator_suggestsSherpaDownloadAndSystemFallbackWhenModelMissing() = runTest {
        val ctx = RuntimeEnvironment.getApplication()
        val sherpa = SherpaOnnxManager(ctx)
        sherpa.deleteModel()
        val coordinator = SttEngineCoordinator(ctx, sherpa)

        val speech = ShortArray(4800) { 1500 }
        val res = coordinator.transcribeAudio(
            pcmShorts = speech,
            mode = SttMode.SHERPA_LOCAL,
            languageMode = VoiceLanguageMode.AUTO_ZH_EN
        )
        assertTrue(res is SttTranscribeResult.Failure)
        val failure = res as SttTranscribeResult.Failure
        assertTrue(failure.suggestDownloadSherpa)
        assertTrue(failure.suggestSystemFallback)
    }

    @Test
    fun chineseNumberItn_convertsCompoundNumbersAndShorthand() {
        assertEquals("我是33", ChineseNumberItn.normalize("我是三十三"))
        assertEquals("8960", ChineseNumberItn.normalize("八千九百六十"))
        assertEquals("9180", ChineseNumberItn.normalize("九千一百八十"))
        assertEquals("1024", ChineseNumberItn.normalize("一千零二十四"))
        assertEquals("3500", ChineseNumberItn.normalize("三千五"))
        assertEquals("3508", ChineseNumberItn.normalize("三千五百零八"))
        assertEquals("250", ChineseNumberItn.normalize("两百五"))
        assertEquals("12000", ChineseNumberItn.normalize("一万二"))
        assertEquals("10005", ChineseNumberItn.normalize("一万零五"))
        assertEquals("11", ChineseNumberItn.normalize("十一"))
        assertEquals("19", ChineseNumberItn.normalize("十九"))
        assertEquals("12月27日", ChineseNumberItn.normalize("十二月二十七日"))
    }

    @Test
    fun chineseNumberItn_convertsDigitSequencesPhonesAndMixedArtifacts() {
        assertEquals("我是33", ChineseNumberItn.normalize("我是三三"))
        assertEquals("8960", ChineseNumberItn.normalize("八九六零"))
        assertEquals("9180", ChineseNumberItn.normalize("九一八零"))
        assertEquals("123456789", ChineseNumberItn.normalize("一二三四五六七八九"))
        assertEquals("8960", ChineseNumberItn.normalize("896零"))
        assertEquals("9180", ChineseNumberItn.normalize("91八0"))
        assertEquals("33", ChineseNumberItn.normalize("3三"))
        assertEquals("2026年", ChineseNumberItn.normalize("二零二六年"))
        assertEquals("电话13800138000", ChineseNumberItn.normalize("电话幺三八洞洞一三八零零零"))
        // Trailing 一 before classifier should remain natural
        assertEquals("100一次", ChineseNumberItn.normalize("100一次"))
        assertEquals("2026一月", ChineseNumberItn.normalize("2026一月"))
    }

    @Test
    fun chineseNumberItn_convertsPercentagesDecimalsAndClearUnits() {
        assertEquals("25%", ChineseNumberItn.normalize("百分之二十五"))
        assertEquals("100%", ChineseNumberItn.normalize("百分之百"))
        assertEquals("3.5%", ChineseNumberItn.normalize("百分之三点五"))
        assertEquals("3.14", ChineseNumberItn.normalize("三点一四"))
        assertEquals("0.05", ChineseNumberItn.normalize("零点零五"))
        assertEquals("明天八点半", ChineseNumberItn.normalize("明天八点半"))
        assertEquals("今年8岁，跑了5公里，住9楼", ChineseNumberItn.normalize("今年八岁，跑了五公里，住九楼"))
    }

    @Test
    fun chineseNumberItn_preservesCommonIdiomsAndIntegratedCleanTranscript() {
        assertEquals("万阳助手", ChineseNumberItn.normalize("万阳助手"))
        assertEquals("十分开心", ChineseNumberItn.normalize("十分开心"))
        assertEquals("千万不要忘记", ChineseNumberItn.normalize("千万不要忘记"))
        assertEquals("心里七上八下", ChineseNumberItn.normalize("心里七上八下"))
        assertEquals("一心一意", ChineseNumberItn.normalize("一心一意"))
        assertEquals("万一出错", ChineseNumberItn.normalize("万一出错"))
        assertEquals("一点一滴", ChineseNumberItn.normalize("一点一滴"))
        assertEquals("我是33，工号8960，密码9180", SttAudioUtils.cleanTranscript("<|zh|><|NEUTRAL|>我是三十三，工号八九六零，密码九千一百八十"))
    }
}
