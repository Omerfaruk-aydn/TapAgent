package app.tapagent.agent

import org.json.JSONArray
import org.json.JSONObject

/** Modele sunulan araç şeması ve araç adları. */
object AgentTools {
    const val OPEN_APP = "open_app"
    const val ANSWER_CALL = "answer_call"
    const val OPEN_URL = "open_url"
    const val SEE_SCREEN = "see_screen"
    const val TAP = "tap"
    const val SWIPE = "swipe"
    const val TYPE_TEXT = "type_text"
    const val PRESS_KEY = "press_key"
    const val WAIT = "wait"
    const val FINISH = "finish"

    fun names(): List<String> = listOf(
        OPEN_APP, ANSWER_CALL, OPEN_URL, SEE_SCREEN, TAP, SWIPE, TYPE_TEXT, PRESS_KEY, WAIT, FINISH
    )

    fun schema(): JSONArray = JSONArray()
        .put(fn(OPEN_APP, "Telefonda yüklü bir uygulamayı görünen adına göre açar.",
            obj("label" to prop("string", "Uygulamanın görünen adı; ör. YouTube, WhatsApp, Ayarlar, Chrome"),
                required = listOf("label"))))
        .put(fn(ANSWER_CALL, "Şu an çalan gelen aramayı cevaplar. Çalan arama yoksa etkisizdir.",
            obj(required = emptyList())))
        .put(fn(OPEN_URL, "http/https adresini varsayılan tarayıcıda açar.",
            obj("url" to prop("string", "Açılacak tam adres; http:// ya da https:// ile başlamalı"),
                required = listOf("url"))))
        .put(fn(SEE_SCREEN, "Ekranın güncel görüntüsünü modele gönderir. Bir işlemden sonra ekranı görmek istediğinde çağır.",
            obj(required = emptyList())))
        .put(fn(TAP, "Ekranda bir noktaya dokunur. Koordinatlar gerçek ekran pikselidir; görüntü orijinal çözünürlük bilgisiyle gelir.",
            obj("x" to prop("number", "X piksel"), "y" to prop("number", "Y piksel"),
                required = listOf("x", "y"))))
        .put(fn(SWIPE, "Ekranda bir noktadan diğerine kaydırır.",
            obj("x1" to prop("number", "Başlangıç X"), "y1" to prop("number", "Başlangıç Y"),
                "x2" to prop("number", "Bitiş X"), "y2" to prop("number", "Bitiş Y"),
                "duration_ms" to prop("integer", "Kaydırma süresi ms (varsayılan 300)"),
                required = listOf("x1", "y1", "x2", "y2"))))
        .put(fn(TYPE_TEXT, "Odaktaki metin alanına metin yazar. Şifre alanlarına yazmaz.",
            obj("text" to prop("string", "Yazılacak metin"), required = listOf("text"))))
        .put(fn(PRESS_KEY, "Sistem tuşuna basar: geri, ana ekran ya da son uygulamalar.",
            obj("key" to prop("string", "Tuş", enumValues = listOf("back", "home", "recents")),
                required = listOf("key"))))
        .put(fn(WAIT, "Kısa süre bekler (en çok 5000 ms).",
            obj("ms" to prop("integer", "Bekleme süresi ms"), required = listOf("ms"))))
        .put(fn(FINISH, "Görev tamamlandığında ya da yapılamadığında döngüyü bitirir.",
            obj("summary" to prop("string", "Kullanıcıya 1-2 cümlelik kısa, dürüst özet"),
                required = listOf("summary"))))

    private fun fn(name: String, description: String, parameters: JSONObject): JSONObject =
        JSONObject().put("type", "function").put(
            "function",
            JSONObject().put("name", name).put("description", description).put("parameters", parameters)
        )

    private fun obj(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val properties = JSONObject()
        for ((key, value) in props) properties.put(key, value)
        val schema = JSONObject().put("type", "object").put("properties", properties)
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return schema
    }

    private fun prop(type: String, description: String, enumValues: List<String>? = null): JSONObject =
        JSONObject().put("type", type).put("description", description).apply {
            if (enumValues != null) put("enum", JSONArray(enumValues))
        }
}
