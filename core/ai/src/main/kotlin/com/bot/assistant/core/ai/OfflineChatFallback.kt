package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.AppLanguage
import kotlin.math.abs

/**
 * Built-in natural Hinglish/Hindi/English conversational engine so JARVIS
 * can hold casual/random voice & text conversations locally even when no
 * GGUF model or Online API key is configured.
 */
object OfflineChatFallback {

    private val JOKES_HINGLISH = listOf(
        "Ek programmer ne apni wife ko bola: Market se 1 liter doodh le aana, agar ande milein to 6 le aana. Woh 6 liter doodh le aaya kyunki ande mil gaye the!",
        "Boss: Tum late kyun aaye? Employee: Sir, neend aa rahi thi, sapne mein coding chal rahi thi aur compile hone mein time lag gaya!",
        "Teacher: Battery aur insaan mein kya farak hai? Student: Sir, battery discharge hoti hai to charge lagti hai, insaan discharge ho to chai lagti hai!"
    )

    private val MOTIVATION_HINGLISH = listOf(
        "Chhote consistent steps bade results laate hain. Aaj bas ek zaroori kaam complete kijiye, baaki sab aasaan lagega.",
        "Perfection ka wait mat kijiye — start kijiye, iterate kijiye, aur har din 1 percent better baniye.",
        "Aapki consistency aapki sabse badi superpower hai. Focus banaye rakhiye."
    )

    private val SHAYARI_HINGLISH = listOf(
        "Manzil unhi ko milti hai jinke sapno mein jaan hoti hai, pankh se kuch nahi hota, hauslon se udaan hoti hai.",
        "Safar chhota ho ya lamba, irada mazboot hona chahiye. Raste khud ban jaate hain jab kaam imaandaar ho."
    )

    fun reply(text: String, language: AppLanguage): String {
        val lower = text.trim().lowercase()
        val seed = abs(lower.hashCode())

        return when {
            lower.contains("kaise ho") || lower.contains("how are you") || lower.contains("kya haal") || lower.contains("कैसे हो") ->
                when (language) {
                    AppLanguage.ENGLISH -> "I am running smoothly and ready to help. How are you doing today?"
                    AppLanguage.HINDI -> "मैं बिल्कुल ठीक हूँ और आपकी मदद के लिए तैयार हूँ। आप कैसे हैं?"
                    AppLanguage.HINGLISH -> "Main bilkul theek hoon aur ready hoon. Batayein, aap kaise hain aur kya kaam hai?"
                }

            lower.contains("who are you") || lower.contains("kaun ho") || lower.contains("tumhara naam") || lower.contains("your name") ->
                when (language) {
                    AppLanguage.ENGLISH -> "I am JARVIS, your hybrid offline-and-online personal assistant on Android."
                    AppLanguage.HINDI -> "मैं JARVIS हूँ, आपका हाइब्रिड ऑफलाइन और ऑनलाइन पर्सनल असिस्टेंट।"
                    AppLanguage.HINGLISH -> "Main JARVIS hoon — aapka hybrid Android assistant. Offline device actions bhi karta hoon aur online mode mein smarter answers deta hoon."
                }

            lower.contains("joke") || lower.contains("funny") || lower.contains("chutkula") || lower.contains("हंसाओ") ->
                JOKES_HINGLISH[seed % JOKES_HINGLISH.size]

            lower.contains("motivat") || lower.contains("quote") || lower.contains("inspire") ->
                MOTIVATION_HINGLISH[seed % MOTIVATION_HINGLISH.size]

            lower.contains("shayari") || lower.contains("poetry") || lower.contains("poem") ->
                SHAYARI_HINGLISH[seed % SHAYARI_HINGLISH.size]

            lower.contains("thank") || lower.contains("shukriya") || lower.contains("dhanyawad") ->
                when (language) {
                    AppLanguage.ENGLISH -> "You are welcome. Let me know whenever you need anything else."
                    AppLanguage.HINDI -> "आपका स्वागत है। कभी भी ज़रूरत हो तो बताइएगा।"
                    AppLanguage.HINGLISH -> "Aapka swagat hai. Jab bhi zaroorat ho, bas boliye."
                }

            lower.contains("good morning") || lower.contains("suprabhat") ->
                "Good morning! Umeed hai aapka din shandaar rahe. Aaj ka plan ya reminder set karoon?"

            lower.contains("good night") || lower.contains("shubh ratri") ->
                "Good night! Aaram kijiye. Subah ke liye alarm lagana ho to boliye 'alarm 7:00 am'."

            lower.contains("bored") || lower.contains("bore ho") ->
                "Bore ho rahe hain? Ek joke sunaun, motivational quote bataun, ya YouTube pe kuch music search karoon?"

            lower.contains("what can you do") || lower.contains("kya kar sakte") ->
                "Main device utilities (battery, torch, volume, alarm, timer, notes, reminders, math), apps open karna, clipboard/type karna, voice conversation, YouTube/Maps/Google search, aur SMS/WhatsApp/call drafts sab handle kar sakta hoon."

            else -> when (language) {
                AppLanguage.ENGLISH ->
                    "I heard: \"$text\". For deeper open-ended chat, load a .gguf model from Hugging Face or add a Gemini/OpenAI key in Models & TTS (Hybrid mode)."
                AppLanguage.HINDI ->
                    "मैंने सुना: \"$text\"। गहरी बातचीत के लिए कृपया Models & TTS में Hugging Face से .gguf मॉडल डाउनलोड करें या Gemini/OpenAI API key जोड़ें।"
                AppLanguage.HINGLISH ->
                    "Samajh gaya: \"$text\". Abhi basic offline conversation mode chal raha hai — full AI chat ke liye Models & TTS mein Hugging Face se local .gguf model download karein ya Gemini/OpenAI API key jodkar Hybrid mode use karein. Aap joke, motivation, device actions, ya 'type: ...' bhi bol sakte hain."
            }
        }
    }
}
