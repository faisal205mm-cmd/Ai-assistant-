package com.example

import com.example.core.SensitiveDataGuard
import com.example.domain.engine.BilingualDateParser
import com.example.domain.engine.LanguageDetector
import com.example.domain.engine.SafeExpressionEvaluator
import com.example.domain.model.ReminderParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovaCoreLogicTest {

    @Test
    fun calculator_handlesArithmeticPercentagesAndBanglaDigits() {
        val basic = SafeExpressionEvaluator.evaluate("(10 + 5) * 4 / 2").getOrThrow()
        assertEquals(30.0, basic.value, 0.0001)

        val pctOf = SafeExpressionEvaluator.evaluate("15% of 200").getOrThrow()
        assertEquals(30.0, pctOf.value, 0.0001)

        val addPct = SafeExpressionEvaluator.evaluate("200 + 10%").getOrThrow()
        assertEquals(220.0, addPct.value, 0.0001)

        val bangla = SafeExpressionEvaluator.evaluate("১০ + ২৫").getOrThrow()
        assertEquals(35.0, bangla.value, 0.0001)
    }

    @Test
    fun calculator_rejectsUnsafeCodeAndDivisionByZero() {
        val divZero = SafeExpressionEvaluator.evaluate("10 / 0")
        assertTrue(divZero.isFailure)

        val injection = SafeExpressionEvaluator.evaluate("Runtime.exec('ls')")
        assertTrue(injection.isFailure)
    }

    @Test
    fun calculator_financialFormulas() {
        val discount = SafeExpressionEvaluator.calculateDiscount(1000.0, 20.0).getOrThrow()
        assertTrue(discount.contains("800"))

        val interest = SafeExpressionEvaluator.calculateSimpleInterest(1000.0, 5.0, 2.0).getOrThrow()
        assertTrue(interest.contains("100"))

        val emi = SafeExpressionEvaluator.calculateMonthlyEmi(12000.0, 0.0, 12).getOrThrow()
        assertTrue(emi.contains("1,000"))
    }

    @Test
    fun bilingualDateParser_parsesEnglishAndBanglaAndDetectsAmbiguity() {
        val now = 1_700_000_000_000L

        val enRel = BilingualDateParser.parse("Drink water", "in 15 minutes", now)
        assertTrue(enRel is ReminderParseResult.Parsed)
        assertEquals(now + 15 * 60_000L, (enRel as ReminderParseResult.Parsed).triggerAtMillis)

        val bnRel = BilingualDateParser.parse("ওষুধ খাওয়া", "১০ মিনিট পর", now)
        assertTrue(bnRel is ReminderParseResult.Parsed)
        assertEquals(now + 10 * 60_000L, (bnRel as ReminderParseResult.Parsed).triggerAtMillis)

        val ambiguous = BilingualDateParser.parse("Meeting", "later", now)
        assertTrue(ambiguous is ReminderParseResult.Ambiguous)

        val noAmPm = BilingualDateParser.parse("Call", "7:30", now)
        assertTrue(noAmPm is ReminderParseResult.Ambiguous)
    }

    @Test
    fun languageDetector_detectsEnglishBanglaAndMixed() {
        assertEquals("en", LanguageDetector.detectLanguage("Hello Nova"))
        assertEquals("bn", LanguageDetector.detectLanguage("হ্যালো নোভা"))
        assertEquals("mixed", LanguageDetector.detectLanguage("আজকে weather কেমন?"))
    }

    @Test
    fun sensitiveDataGuard_blocksSecretsAndAllowsPreferences() {
        assertNotNull(SensitiveDataGuard.checkMemorySafety("My password is 123456"))
        assertNotNull(SensitiveDataGuard.checkMemorySafety("আমার পিন নম্বর ৪৩২১"))
        assertNotNull(SensitiveDataGuard.checkMemorySafety("Card: 4111 2222 3333 4444"))
        assertNotNull(SensitiveDataGuard.checkMemorySafety("key AIzaSyABCDEFGHIJKLMNOPQRSTUV123456"))
        assertNull(SensitiveDataGuard.checkMemorySafety("Prefer concise Bangla replies"))
    }

    @Test
    fun phoneNumberNormalizer_handlesBanglaAndInternationalFormats() {
        assertEquals("+8801712345678", com.example.tools.PhoneNumberNormalizer.toDialable("+880 1712-345678"))
        assertEquals("8801712345678", com.example.tools.PhoneNumberNormalizer.toWhatsAppDigits("01712345678"))
        assertEquals("8801712345678", com.example.tools.PhoneNumberNormalizer.toWhatsAppDigits("০১৭১২৩৪৫৬৭৮"))
        assertTrue(com.example.tools.PhoneNumberNormalizer.looksLikePhoneNumber("+880 1712-345678"))
        assertTrue(!com.example.tools.PhoneNumberNormalizer.looksLikePhoneNumber("Rahim"))
    }

    @Test
    fun voiceCommandRouter_routesBanglishBanglaAndEnglishActions() {
        val waCall = com.example.domain.engine.VoiceCommandRouter.parse("WhatsApp e Rahim ke call dao")
        assertNotNull(waCall)
        assertEquals("whatsapp_call", waCall?.args?.get("actionType"))
        assertTrue(waCall?.args?.get("contact")?.contains("Rahim", true) == true)

        val waMsg = com.example.domain.engine.VoiceCommandRouter.parse("WhatsApp e Ammu ke message dao: Ami aschi")
        assertNotNull(waMsg)
        assertEquals("whatsapp_message", waMsg?.args?.get("actionType"))
        assertTrue(waMsg?.args?.get("message")?.contains("Ami aschi", true) == true)

        val phoneCall = com.example.domain.engine.VoiceCommandRouter.parse("Call Mom")
        assertNotNull(phoneCall)
        assertEquals("phone_call", phoneCall?.args?.get("actionType"))
        assertEquals("Mom", phoneCall?.args?.get("contact"))

        val yt = com.example.domain.engine.VoiceCommandRouter.parse("YouTube e Bangla natok video khuje dao")
        assertNotNull(yt)
        assertEquals("youtube_search", yt?.args?.get("actionType"))
        assertTrue(yt?.args?.get("message")?.contains("Bangla natok", true) == true)

        val google = com.example.domain.engine.VoiceCommandRouter.parse("Google e today gold price search koro")
        assertNotNull(google)
        assertEquals("google_search", google?.args?.get("actionType"))
        assertTrue(google?.args?.get("message")?.contains("gold price", true) == true)

        val bnGoogle = com.example.domain.engine.VoiceCommandRouter.parse("গুগলে ঢাকার আবহাওয়া সার্চ করো")
        assertNotNull(bnGoogle)
        assertEquals("google_search", bnGoogle?.args?.get("actionType"))
    }

    @Test
    fun apiKeyFormatter_normalizesValidatesAndMasks() {
        val sample = "  DEMO_KEY_1234567890_ABCD \n"
        assertEquals("DEMO_KEY_1234567890_ABCD", com.example.core.ApiKeyFormatter.normalize(sample))
        assertTrue(com.example.core.ApiKeyFormatter.looksValidFormat(sample))
        assertTrue(!com.example.core.ApiKeyFormatter.looksValidFormat("too short"))
        assertTrue(!com.example.core.ApiKeyFormatter.looksValidFormat("invalid key with spaces!"))
        assertEquals("DEMO••••••ABCD", com.example.core.ApiKeyFormatter.mask(sample))
        assertEquals("", com.example.core.ApiKeyFormatter.mask("   "))
    }

    @Test
    fun voiceStopCommandDetector_recognizesStopPhrasesAndIgnoresNormalQuestions() {
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("Stop"))
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("stop listening!"))
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("Off koro"))
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("bondho koro"))
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("থামো"))
        assertTrue(com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("বন্ধ করো।"))
        assertTrue(!com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("What is the weather in Dhaka?"))
        assertTrue(!com.example.domain.engine.VoiceStopCommandDetector.isStopCommand("আজকে কী বার?"))
    }
}
