package app.rutea.android.core

import android.content.Intent
import android.net.Uri
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "I'm on my way" for the recipient. Rutea writes it and the driver sends it from WhatsApp or Messages (same as iOS CustomerMessage). */
object CustomerMessage {
    sealed interface Moment {
        data class Arriving(val at: Instant) : Moment
        data object OnTheWay : Moment
        data object Here : Moment
    }

    private val dialCodes = mapOf(
        "ES" to "34", "PT" to "351", "FR" to "33", "IT" to "39", "DE" to "49", "AT" to "43", "CH" to "41", "BE" to "32", "NL" to "31",
        "GB" to "44", "IE" to "353", "BR" to "55", "AD" to "376", "US" to "1", "CA" to "1",
    )

    /** Countries whose national numbers start with a 0 that is dropped after the country code. */
    private val trunkZero = setOf("FR", "DE", "AT", "CH", "BE", "NL", "GB", "IE")

    /** Digits with country code, as WhatsApp wants them; null when it can't be known. */
    fun international(phone: String, country: String): String? {
        val raw = phone.trim()
        val digits = raw.filter { it in '0'..'9' }
        val c = country.uppercase(Locale.ROOT)
        if (digits.length < 6) return null
        if (raw.startsWith("+")) return digits
        if (digits.startsWith("00")) return digits.drop(2)
        val code = dialCodes[c] ?: return null
        // "34 600 11 22 33" without the plus: Spanish numbers have nine digits.
        if (code == "34" && digits.length == 11 && digits.startsWith("34")) return digits
        return code + if (c in trunkZero) digits.removePrefix("0") else digits
    }

    /** In the recipient's language, which isn't always the driver's. */
    fun text(moment: Moment, address: String, country: String, zone: ZoneId = ZoneId.systemDefault(), link: String? = null): String {
        val time = (moment as? Moment.Arriving)?.at?.atZone(zone)?.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
        fun pick(arriving: String, onTheWay: String, here: String) = when (moment) {
            is Moment.Arriving -> arriving
            Moment.OnTheWay -> onTheWay
            Moment.Here -> here
        }
        val follow = if (link == null) "" else "\n" + when (country.uppercase(Locale.ROOT)) {
            "PT", "BR" -> "Acompanhe a sua entrega aqui: "
            "FR" -> "Suivez votre livraison ici : "
            "IT" -> "Segui la consegna qui: "
            "DE", "AT" -> "Verfolgen Sie Ihre Lieferung hier: "
            "GB", "IE", "US" -> "Follow your delivery here: "
            else -> "Sigue tu entrega aquí: "
        } + link
        return when (country.uppercase(Locale.ROOT)) {
            "PT", "BR" -> "Olá, sou o seu entregador. " + pick("Chego a $address por volta das $time.", "Estou a caminho de $address.", "Já cheguei a $address.")
            "FR" -> "Bonjour, je suis votre livreur. " + pick("J'arrive vers $time à cette adresse : $address.", "Je suis en route vers cette adresse : $address.", "Je suis arrivé à cette adresse : $address.")
            "IT" -> "Buongiorno, sono il corriere. " + pick("Arrivo verso le $time a questo indirizzo: $address.", "Sto arrivando a questo indirizzo: $address.", "Sono arrivato a questo indirizzo: $address.")
            "DE", "AT" -> "Hallo, hier ist Ihr Paketbote. " + pick("Ich komme gegen $time Uhr zu dieser Adresse: $address.", "Ich bin unterwegs zu dieser Adresse: $address.", "Ich bin jetzt hier: $address.")
            "GB", "IE", "US" -> "Hello, this is your delivery driver. " + pick("I'll be at $address around $time.", "I'm on my way to $address.", "I'm at $address now.")
            else -> "Hola, soy tu repartidor. " + pick("Llego a $address sobre las $time.", "Voy de camino a $address.", "Ya estoy en $address.")
        } + follow
    }

    fun whatsApp(phone: String, country: String, text: String): Intent? =
        international(phone, country)?.let { Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$it?text=${Uri.encode(text)}")) }

    fun sms(phone: String, country: String, text: String): Intent {
        val number = international(phone, country)?.let { "+$it" } ?: phone.filter { it in '0'..'9' }
        return Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).putExtra("sms_body", text)
    }
}
