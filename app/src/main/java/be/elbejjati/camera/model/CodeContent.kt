package be.elbejjati.camera.model

import java.net.URI
import java.net.URISyntaxException

/** Ce que dit un QR code, et donc ce que l'app peut en faire. */
sealed interface CodeContent {
    /** Texte d'origine, copiable dans tous les cas. */
    val raw: String

    /** @param host site ouvert, montré avant d'y aller. */
    data class Link(override val raw: String, val url: String, val host: String) : CodeContent

    data class Wifi(
        override val raw: String,
        val name: String,
        val password: String?,
        val security: WifiSecurity,
        val hidden: Boolean,
    ) : CodeContent

    /** Appareil de la maison connectée. */
    data class Matter(override val raw: String) : CodeContent

    data class Phone(override val raw: String, val number: String) : CodeContent

    data class Mail(override val raw: String, val address: String) : CodeContent

    data class Place(override val raw: String) : CodeContent

    data class Text(override val raw: String) : CodeContent

    companion object {
        private val MATTER = Regex("MT:[A-Z0-9.-]{19,}")
        private const val WIFI = "WIFI:"

        fun of(text: String): CodeContent {
            val raw = text.trim()
            return when {
                raw.startsWith(WIFI, ignoreCase = true) -> wifi(raw)
                MATTER.matches(raw) -> Matter(raw)
                raw.startsWith("tel:", ignoreCase = true) -> Phone(raw, raw.substringAfter(':'))
                raw.startsWith("mailto:", ignoreCase = true) -> Mail(raw, raw.substringAfter(':').substringBefore('?'))
                raw.startsWith("geo:", ignoreCase = true) -> Place(raw)
                else -> link(raw)
            } ?: Text(raw)
        }

        private fun link(raw: String): Link? {
            val url = if (raw.startsWith("www.", ignoreCase = true)) "https://$raw" else raw
            val address = try {
                URI(url)
            } catch (_: URISyntaxException) {
                return null
            }
            val web = address.scheme?.lowercase() in setOf("http", "https")
            return address.host?.takeIf { web }?.let { Link(raw, url, it.removePrefix("www.")) }
        }

        /** Format WIFI:T:WPA;S:nom;P:mot de passe;H:true;; avec les caractères spéciaux précédés d'une barre oblique inverse. */
        private fun wifi(raw: String): Wifi? {
            val fields = fields(raw.drop(WIFI.length))
            val name = fields["S"]?.takeIf { it.isNotEmpty() } ?: return null
            val password = fields["P"]?.takeIf { it.isNotEmpty() }
            val security = WifiSecurity.of(fields["T"].orEmpty(), password != null)
            return Wifi(raw, name, password, security, fields["H"].equals("true", ignoreCase = true))
        }

        private fun fields(text: String): Map<String, String> {
            val fields = LinkedHashMap<String, String>()
            val current = StringBuilder()
            var key: String? = null
            var escaped = false
            for (char in text) {
                when {
                    escaped -> {
                        current.append(char)
                        escaped = false
                    }
                    char == '\\' -> escaped = true
                    char == ':' && key == null -> {
                        key = current.toString().uppercase()
                        current.clear()
                    }
                    char == ';' -> {
                        key?.let { fields.putIfAbsent(it, current.toString().removeSurrounding("\"")) }
                        key = null
                        current.clear()
                    }
                    else -> current.append(char)
                }
            }
            return fields
        }
    }
}

enum class WifiSecurity {
    OPEN, WPA, SAE, WEP;

    companion object {
        fun of(name: String, hasPassword: Boolean): WifiSecurity = when (name.uppercase()) {
            "WEP" -> WEP
            "SAE", "WPA3" -> SAE
            "WPA", "WPA2", "WPA/WPA2" -> WPA
            else -> if (hasPassword) WPA else OPEN
        }
    }
}

/** @param corners coins du code, en part du capteur. */
data class CodeHit(val content: CodeContent, val corners: List<SensorPoint>)
