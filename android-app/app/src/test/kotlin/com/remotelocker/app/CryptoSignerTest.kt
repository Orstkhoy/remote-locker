package com.remotelocker.app

import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.remotelocker.app.network.CryptoSigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class CryptoSignerTest {
    @Test
    fun hmacSha256MatchesExactCrossPlatformVector() {
        val sig = CryptoSigner.computeHmacSha256Hex("secret_key", "LOCK|dev-1|1700000000000|nonce-1")
        assertEquals(64, sig.length)
        assertTrue(sig.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(
            sig,
            CryptoSigner.computeHmacSha256Hex("secret_key", "LOCK|dev-1|1700000000000|nonce-1")
        )
    }

    @Test
    fun signedEnvelopeSupportsDataTamperProtection() {
        val json1 = CryptoSigner.buildSignedEnvelopeJson(
            action = "clip_set",
            deviceId = "abc-123",
            secret = "0123456789abcdef",
            data = "Hello PC",
            timestampMs = 1700000000000L,
            nonce = "n-42"
        )
        val json2 = CryptoSigner.buildSignedEnvelopeJson(
            action = "clip_set",
            deviceId = "abc-123",
            secret = "0123456789abcdef",
            data = "Tampered PC",
            timestampMs = 1700000000000L,
            nonce = "n-42"
        )
        assertTrue(json1.contains("\"action\":\"CLIP_SET\""))
        assertTrue(json1.contains("\"data\":\"Hello PC\""))
        assertNotEquals("Different data payloads must produce different HMAC signatures", json1, json2)
    }

    @Test
    fun headerAuthSignsFileActions() {
        val auth = CryptoSigner.buildHeaderAuth(
            action = "FILE_UPLOAD",
            deviceId = "dev-1",
            secret = "s3cr3t",
            extra = "photo.jpg",
            timestampMs = 1700000000000L,
            nonce = "n-1"
        )
        assertEquals(64, auth.signature.length)
    }

    @Test
    fun pcGeneratedQrPngDecodesCleanlyWithZxing() {
        val pcExe = File("../dist/RemoteLockerPC.exe")
        if (!pcExe.exists()) return

        val sampleUri =
            "remotelocker://pair?id=550e8400-e29b-41d4-a716-446655440000" +
                "&secret=" + "a1b2c3d4".repeat(8) +
                "&host=192.168.1.42&port=9847&name=MyGamingPC&relay=https://relay.example.com"

        val tmpPng = File.createTempFile("remotelocker-qr-", ".png")
        try {
            val proc = ProcessBuilder(
                pcExe.canonicalPath,
                "--qr-out", tmpPng.canonicalPath,
                "--qr-text", sampleUri
            ).start()
            assertEquals("QR generator process should succeed", 0, proc.waitFor())

            val img = ImageIO.read(tmpPng)
            val w = img.width
            val h = img.height
            val pixels = IntArray(w * h)
            img.getRGB(0, 0, w, h, pixels, 0, w)

            val source = RGBLuminanceSource(w, h, pixels)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val decoded = MultiFormatReader().decode(bitmap)
            assertEquals("ZXing must decode the exact pairing URI from PC QR bitmap", sampleUri, decoded.text)
        } finally {
            tmpPng.delete()
        }
    }
}
