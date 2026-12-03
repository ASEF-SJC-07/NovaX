package app.novax.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {
    @Test
    fun yamlNodesBecomeSeparateServers() {
        val yaml = """
            proxies:
              - name: "node-vless"
                type: vless
                server: 192.0.2.10
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: example.invalid
                ws-opts:
                  path: /ws
              - name: "node-trojan"
                type: trojan
                server: example.invalid
                port: 443
                password: pw
                sni: example.invalid
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(listOf("node-vless", "node-trojan"), profiles.map { it.name })
        assertEquals(listOf("vless", "trojan"), profiles.map { it.type })
    }

    @Test
    fun unsupportedNodesAlsoKeepTheFullMihomoProfile() {
        val yaml = """
            proxies:
              - name: "node-vless"
                type: vless
                server: 192.0.2.10
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: example.invalid
                ws-opts:
                  path: /ws
              - name: "modern-hysteria"
                type: hysteria2
                server: 192.0.2.20
                port: 8443
                password: test-password
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(listOf("vless", "clash"), profiles.map { it.type })
        assertEquals("node-vless", profiles.first().name)
        assertEquals(yaml, profiles.last().link)
    }

    @Test
    fun providerBasedYamlIsPreservedAsNativeMihomoProfile() {
        val yaml = """
            proxy-providers:
              remote:
                type: http
                url: https://example.invalid/subscription
                path: ./providers/remote.yaml
                interval: 3600
            proxy-groups:
              - name: PROXY
                type: select
                use:
                  - remote
            rules:
              - MATCH,PROXY
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(1, profiles.size)
        assertEquals("clash", profiles.single().type)
        assertEquals(yaml, profiles.single().link)
        assertTrue(profiles.single().name.isNotBlank())
    }
}
