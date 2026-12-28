package be.elbejjati.camera.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeContentTest {
    @Test
    fun `un lien montre le site avant de l'ouvrir`() {
        val link = CodeContent.of("https://www.cafeduport.example/menu?table=4") as CodeContent.Link
        assertEquals("cafeduport.example", link.host)
        assertEquals("https://www.cafeduport.example/menu?table=4", link.url)
        assertEquals("https://www.exemple.be", (CodeContent.of("www.exemple.be") as CodeContent.Link).url)
    }

    @Test
    fun `une adresse trompeuse montre le vrai site`() {
        assertEquals("pirate.example", (CodeContent.of("https://banque.be@pirate.example/") as CodeContent.Link).host)
    }

    @Test
    fun `un réseau Wi-Fi garde ses caractères spéciaux`() {
        val wifi = CodeContent.of("""WIFI:T:WPA;S:Café \"du\" Port\;1;P:a\:b\\c;H:true;;""") as CodeContent.Wifi
        assertEquals("""Café "du" Port;1""", wifi.name)
        assertEquals("""a:b\c""", wifi.password)
        assertEquals(WifiSecurity.WPA, wifi.security)
        assertTrue(wifi.hidden)
    }

    @Test
    fun `le type de sécurité suit le code, ou le mot de passe`() {
        fun security(text: String) = (CodeContent.of(text) as CodeContent.Wifi).security
        assertEquals(WifiSecurity.OPEN, security("WIFI:S:Parc;;"))
        assertEquals(WifiSecurity.OPEN, security("WIFI:T:nopass;S:Parc;;"))
        assertEquals(WifiSecurity.WPA, security("WIFI:S:Parc;P:secret;;"))
        assertEquals(WifiSecurity.SAE, security("WIFI:T:SAE;S:Parc;P:secret;;"))
        assertEquals(WifiSecurity.WEP, security("wifi:T:WEP;S:Parc;P:secret;;"))
    }

    @Test
    fun `chaque sorte de code a son action`() {
        assertTrue(CodeContent.of("MT:Y3.13OTB00KA0648G00") is CodeContent.Matter)
        assertEquals("+3225550100", (CodeContent.of("tel:+3225550100") as CodeContent.Phone).number)
        assertEquals("bonjour@exemple.be", (CodeContent.of("mailto:bonjour@exemple.be?subject=a") as CodeContent.Mail).address)
        assertTrue(CodeContent.of("geo:50.85,4.35") is CodeContent.Place)
    }

    @Test
    fun `tout le reste est du texte, à copier`() {
        for (text in listOf("bonjour", "WIFI:T:WPA;;", "https://", "ftp://exemple.be", "javascript:alert(1)", "http://a b", "")) {
            assertTrue(text, CodeContent.of(text) is CodeContent.Text)
        }
    }
}
