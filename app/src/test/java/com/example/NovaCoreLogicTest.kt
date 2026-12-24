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

    @Test
    fun voiceCommandRouter_handlesBanglaAppsSettingsAndGeneralQuestions() {
        val fb = com.example.domain.engine.VoiceCommandRouter.parse("ফেসবুক খোলো")
        assertNotNull(fb)
        assertEquals("app_launcher", fb?.toolId)
        assertEquals("Facebook", fb?.args?.get("query"))

        val chatGpt = com.example.domain.engine.VoiceCommandRouter.parse("চ্যাটজিপিটি ওপেন করো")
        assertNotNull(chatGpt)
        assertEquals("app_launcher", chatGpt?.toolId)
        assertEquals("ChatGPT", chatGpt?.args?.get("query"))

        val wifi = com.example.domain.engine.VoiceCommandRouter.parse("ওয়াইফাই সেটিংস খোলো")
        assertNotNull(wifi)
        assertEquals("device_settings", wifi?.toolId)
        assertEquals("wifi", wifi?.args?.get("query"))

        val waBangla = com.example.domain.engine.VoiceCommandRouter.parse("হোয়াটসঅ্যাপে রহিমকে কল দাও")
        assertNotNull(waBangla)
        assertEquals("whatsapp_call", waBangla?.args?.get("actionType"))
        assertTrue(waBangla?.args?.get("contact")?.contains("রহিম") == true)

        val generalQ = com.example.domain.engine.VoiceCommandRouter.parse("বাংলাদেশের রাজধানী কী?")
        assertNull(generalQ)

        val phonePriceQ = com.example.domain.engine.VoiceCommandRouter.parse("এই ফোনের দাম কত?")
        assertNull(phonePriceQ)
    }

    @Test
    fun speechTextProcessor_cleansMarkdownEmojisAndExpandsBilingualSymbols() {
        val bn = com.example.domain.engine.SpeechTextProcessor.cleanForSpeech(
            "আজকের দাম ৳৫০০ এবং ২০% ছাড় 🚀 দেখুন [বিস্তারিত](https://example.com) ```val x = 1```",
            preferBangla = true
        )
        assertTrue(bn.contains("টাকা"))
        assertTrue(bn.contains("শতাংশ"))
        assertTrue(bn.contains("বিস্তারিত"))
        assertTrue(!bn.contains("https://"))
        assertTrue(!bn.contains("🚀"))
        assertTrue(!bn.contains("val x = 1"))

        val en = com.example.domain.engine.SpeechTextProcessor.cleanForSpeech(
            "Temp is 32°C & humidity 70% **today** 😎",
            preferBangla = false
        )
        assertTrue(en.contains("degrees Celsius"))
        assertTrue(en.contains("and"))
        assertTrue(en.contains("70 percent"))
        assertTrue(!en.contains("**"))
        assertTrue(!en.contains("😎"))
    }

    @Test
    fun speechTextProcessor_splitsLongTextWithoutCuttingWords() {
        val sentence = "আমি বাংলায় গান গাই এবং আমি বাংলায় কথা বলি। এটি একটি দীর্ঘ বাক্য যেখানে প্রতিটি শব্দ সম্পূর্ণভাবে আলাদা রাখা হয়েছে যাতে ভয়েস কখনো শব্দের মাঝখানে কেটে না যায়।"
        val chunks = com.example.domain.engine.SpeechTextProcessor.splitIntoChunks(sentence, maxLen = 60)
        assertTrue(chunks.size >= 2)
        // Rejoining words must preserve every word without splitting inside any word
        val originalWords = sentence.split(Regex("\\s+")).filter { it.isNotBlank() }
        val chunkedWords = chunks.joinToString(" ").split(Regex("\\s+")).filter { it.isNotBlank() }
        assertEquals(originalWords, chunkedWords)
    }

    @Test
    fun speechMatchSelector_prefersConfidentCommandCandidate() {
        val bestCmd = com.example.domain.engine.SpeechMatchSelector.pickBest(
            matches = listOf("ফেস বুক খোল", "ফেসবুক খোলো", "হ্যালো"),
            confidenceScores = floatArrayOf(0.80f, 0.72f, 0.30f)
        )
        assertEquals("ফেসবুক খোলো", bestCmd)

        val bestStop = com.example.domain.engine.SpeechMatchSelector.pickBest(
            matches = listOf("বন্ড করো", "বন্ধ করো"),
            confidenceScores = floatArrayOf(0.75f, 0.68f)
        )
        assertEquals("বন্ধ করো", bestStop)

        val keepNormal = com.example.domain.engine.SpeechMatchSelector.pickBest(
            matches = listOf("আজকে ঢাকার আবহাওয়া কেমন", "অন্য কিছু"),
            confidenceScores = floatArrayOf(0.92f, 0.40f)
        )
        assertEquals("আজকে ঢাকার আবহাওয়া কেমন", keepNormal)
    }

    @Test
    fun connectedAppDataHelper_filtersOtpNoiseAndBuildsPrompt() {
        assertTrue(com.example.core.ConnectedAppDataHelper.looksLikeSensitiveOtp("bKash", "Your OTP is 482913"))
        assertTrue(com.example.core.ConnectedAppDataHelper.looksLikeSensitiveOtp("সতর্কতা", "আপনার ভেরিফিকেশন কোড 5544"))
        assertTrue(!com.example.core.ConnectedAppDataHelper.looksLikeSensitiveOtp("Rahim", "ভাই কালকে সকাল ১০টায় দেখা হবে?"))

        assertTrue(com.example.core.ConnectedAppDataHelper.isNoiseNotification("3 new messages", ""))
        assertTrue(!com.example.core.ConnectedAppDataHelper.isNoiseNotification("Ammu", "বাসায় ফিরছো কখন?"))

        val prompt = com.example.core.ConnectedAppDataHelper.buildSummaryPrompt(
            "WhatsApp",
            listOf(
                com.example.domain.model.ConnectedAppEvent(
                    packageName = "com.whatsapp",
                    appName = "WhatsApp",
                    source = "notification",
                    title = "Rahim",
                    content = "Meet at 5 PM"
                )
            )
        )
        assertTrue(prompt.contains("WhatsApp"))
        assertTrue(prompt.contains("Rahim"))
        assertTrue(prompt.contains("Meet at 5 PM"))
    }

    @Test
    fun youtubeResultParser_parsesViewsRanksBestAndExtractsUrls() {
        assertEquals(1_200_000L, com.example.tools.YouTubeResultParser.parseViewCount("1.2M views"))
        assertEquals(450_000L, com.example.tools.YouTubeResultParser.parseViewCount("450K views"))
        assertEquals(12_345L, com.example.tools.YouTubeResultParser.parseViewCount("12,345 views"))

        val candidates = listOf(
            com.example.tools.YouTubeVideoCandidate(
                videoId = "vid111111",
                title = "Random Funny Cat Clip",
                channel = "Cats TV",
                viewCountText = "5,000,000 views",
                viewCountNumeric = 5_000_000L,
                durationText = "1:12",
                publishedText = ""
            ),
            com.example.tools.YouTubeVideoCandidate(
                videoId = "vid222222",
                title = "Python Tutorial for Beginners Bangla",
                channel = "Code Bangla",
                viewCountText = "320K views",
                viewCountNumeric = 320_000L,
                durationText = "45:20",
                publishedText = ""
            )
        )

        val ranked = com.example.tools.YouTubeResultParser.rankBestVideos("Python tutorial Bangla", candidates)
        assertEquals("vid222222", ranked.first().videoId)

        assertEquals(
            "https://youtu.be/abc123XYZ",
            com.example.tools.YouTubeResultParser.extractFirstUrl("NotebookLM diye https://youtu.be/abc123XYZ er audio overview")
        )
    }

    @Test
    fun voiceCommandRouter_routesBestVideoNotebookLmVideoCallAndShare() {
        val bestYt = com.example.domain.engine.VoiceCommandRouter.parse("YouTube e Python tutorial best video konta")
        assertNotNull(bestYt)
        assertEquals("youtube_best_video", bestYt?.args?.get("actionType"))
        assertTrue(bestYt?.args?.get("message")?.contains("Python", true) == true)

        val bnBestYt = com.example.domain.engine.VoiceCommandRouter.parse("ইউটিউবে সেরা পাইথন ভিডিও কোনটা")
        assertNotNull(bnBestYt)
        assertEquals("youtube_best_video", bnBestYt?.args?.get("actionType"))

        val nblm = com.example.domain.engine.VoiceCommandRouter.parse("NotebookLM diye AI news er audio overview banao")
        assertNotNull(nblm)
        assertEquals("notebooklm_overview", nblm?.args?.get("actionType"))
        assertTrue(nblm?.args?.get("message")?.contains("AI news", true) == true)

        val waVideo = com.example.domain.engine.VoiceCommandRouter.parse("WhatsApp e Rahim ke video call dao")
        assertNotNull(waVideo)
        assertEquals("whatsapp_call", waVideo?.args?.get("actionType"))
        assertEquals("video", waVideo?.args?.get("callMode"))

        val share = com.example.domain.engine.VoiceCommandRouter.parse("Send this to ChatGPT: Explain Kotlin coroutines")
        assertNotNull(share)
        assertEquals("share_text", share?.args?.get("actionType"))
        assertEquals("ChatGPT", share?.args?.get("appName"))
        assertEquals("Explain Kotlin coroutines", share?.args?.get("message"))
    }

    @Test
    fun voiceCommandRouter_routesChatGptImageAndValidatesKey() {
        val banglish = com.example.domain.engine.VoiceCommandRouter.parse("ChatGPT diye ekti sundor paharer image generate kore dao")
        assertNotNull(banglish)
        assertEquals("chatgpt_image", banglish?.args?.get("actionType"))
        assertTrue(banglish?.args?.get("message")?.contains("paharer", true) == true)

        val bangla = com.example.domain.engine.VoiceCommandRouter.parse("চ্যাটজিপিটি দিয়ে একটি বিড়ালের ছবি বানাও")
        assertNotNull(bangla)
        assertEquals("chatgpt_image", bangla?.args?.get("actionType"))
        assertTrue(bangla?.args?.get("message")?.contains("বিড়ালের") == true)

        val english = com.example.domain.engine.VoiceCommandRouter.parse("Generate an image of a futuristic Dhaka city with ChatGPT")
        assertNotNull(english)
        assertEquals("chatgpt_image", english?.args?.get("actionType"))
        assertTrue(english?.args?.get("message")?.contains("Dhaka", true) == true)

        assertTrue(!com.example.tools.OpenAiImageGenerator.isKeyUsable(""))
        assertTrue(!com.example.tools.OpenAiImageGenerator.isKeyUsable("OPENAI_API_KEY_DEFAULT_VALUE"))
        assertTrue(com.example.tools.OpenAiImageGenerator.isKeyUsable("sk-test1234567890abcdef"))
    }

    @Test
    fun deviceAssistantRouting_andTimerDurationParser_workInBanglaAndEnglish() {
        val alarmBn = com.example.domain.engine.VoiceCommandRouter.parse("সকাল ৭টায় অ্যালার্ম সেট করো")
        assertNotNull(alarmBn)
        assertEquals("device_assistant", alarmBn?.toolId)
        assertEquals("set_alarm", alarmBn?.args?.get("actionType"))

        val alarmEn = com.example.domain.engine.VoiceCommandRouter.parse("Set an alarm for 6:30 AM")
        assertNotNull(alarmEn)
        assertEquals("device_assistant", alarmEn?.toolId)
        assertEquals("set_alarm", alarmEn?.args?.get("actionType"))

        val showAlarms = com.example.domain.engine.VoiceCommandRouter.parse("Show my alarms")
        assertNotNull(showAlarms)
        assertEquals("show_alarms", showAlarms?.args?.get("actionType"))

        val timer = com.example.domain.engine.VoiceCommandRouter.parse("১০ মিনিটের টাইমার দাও")
        assertNotNull(timer)
        assertEquals("device_assistant", timer?.toolId)
        assertEquals("set_timer", timer?.args?.get("actionType"))

        val torchOn = com.example.domain.engine.VoiceCommandRouter.parse("Torch on koro")
        assertEquals("flashlight_on", torchOn?.args?.get("actionType"))

        val torchOff = com.example.domain.engine.VoiceCommandRouter.parse("টর্চ বন্ধ করো")
        assertEquals("flashlight_off", torchOff?.args?.get("actionType"))

        val heyGoogle = com.example.domain.engine.VoiceCommandRouter.parse("Hey Google open koro")
        assertEquals("open_assistant", heyGoogle?.args?.get("actionType"))

        assertEquals(600, com.example.tools.TimerDurationParser.parseSeconds("১০ মিনিটের টাইমার"))
        assertEquals(4500, com.example.tools.TimerDurationParser.parseSeconds("1 hour 15 minutes"))
        assertEquals(30, com.example.tools.TimerDurationParser.parseSeconds("30 seconds"))
    }

    @Test
    fun geminiNeuralTtsHelpers_parseAudioAndResolveFemalePersona() {
        assertEquals(24_000, com.example.voice.GeminiAudioParser.parseSampleRate("audio/L16;codec=pcm;rate=24000"))
        assertEquals(16_000, com.example.voice.GeminiAudioParser.parseSampleRate("audio/pcm; rate=16000"))
        assertEquals(24_000, com.example.voice.GeminiAudioParser.parseSampleRate(null))

        val wavHeader = ByteArray(48)
        "RIFF".encodeToByteArray().copyInto(wavHeader, 0)
        "WAVE".encodeToByteArray().copyInto(wavHeader, 8)
        wavHeader[44] = 0x10
        val stripped = com.example.voice.GeminiAudioParser.stripWavHeaderIfPresent(wavHeader)
        assertEquals(4, stripped.size)
        assertEquals(0x10.toByte(), stripped[0])

        val silentPcm = ByteArray(64)
        val silentLevel = com.example.voice.GeminiAudioParser.computePcm16RmsLevel(silentPcm, 0, silentPcm.size)
        assertTrue(silentLevel <= 0.1f)

        val loudPcm = ByteArray(4) { 0x00 }
        loudPcm[1] = 0x40 // ~0.5 full scale
        loudPcm[3] = 0xC0.toByte() // ~-0.5 full scale
        val loudLevel = com.example.voice.GeminiAudioParser.computePcm16RmsLevel(loudPcm, 0, loudPcm.size)
        assertTrue(loudLevel > 0.5f)

        val promptBn = com.example.voice.GeminiAudioParser.buildSpeechPrompt(
            text = "হ্যালো, আমি নোভা।",
            wantsBangla = true,
            style = com.example.domain.model.VoiceStyle.NATURAL,
            isFemale = true
        )
        assertTrue(promptBn.contains("real human female"))
        assertTrue(promptBn.contains("Bangladeshi Bangla"))
        assertTrue(promptBn.contains("হ্যালো, আমি নোভা।"))

        val defaultFemale = com.example.domain.model.NovaSettings()
        assertEquals("Aoede", com.example.voice.GeminiNeuralTtsEngine.resolvePersonaName(defaultFemale))

        val customFemale = defaultFemale.copy(neuralVoiceName = "Leda")
        assertEquals("Leda", com.example.voice.GeminiNeuralTtsEngine.resolvePersonaName(customFemale))

        val forcedMale = defaultFemale.copy(preferredGender = com.example.domain.model.VoiceGender.MALE, neuralVoiceName = "Aoede")
        assertEquals("Charon", com.example.voice.GeminiNeuralTtsEngine.resolvePersonaName(forcedMale))
    }
}
