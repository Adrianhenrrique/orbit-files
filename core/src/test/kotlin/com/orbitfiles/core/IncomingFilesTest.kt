package com.orbitfiles.core

import org.junit.Test

class IncomingFilesTest {
    @Test fun sanitize() {
        kotlin.test.assertEquals("foto_2026_ok.jpg", FileOps.sanitizeName("foto/2026:ok.jpg"))
        kotlin.test.assertEquals("arquivo", FileOps.sanitizeName("  ..  "))
        kotlin.test.assertEquals("a_b.txt", FileOps.sanitizeName("a\nb.txt"))
        val long = FileOps.sanitizeName("x".repeat(400) + ".pdf")
        kotlin.test.assertTrue(long.endsWith(".pdf") && long.toByteArray().size <= 200)
        kotlin.test.assertNull(FileOps.validateName(FileOps.sanitizeName("<>|?*\"")))
    }

    @Test fun copyStreamAtomicAndCancellable() {
        val d = tempDir()
        val out = java.io.File(d, "recebido.bin")
        kotlin.test.assertEquals(5L, FileOps.copyStream("olá!".byteInputStream(), out))
        kotlin.test.assertEquals("olá!", out.readText())
        kotlin.test.assertFailsWith<java.io.IOException> { FileOps.copyStream("x".byteInputStream(), out) }
        val token = CancelToken()
        kotlin.test.assertFailsWith<OperationCancelledException> {
            FileOps.copyStream(ByteArray(2_000_000).inputStream(), java.io.File(d, "grande.bin"), token) { token.cancel() }
        }
        kotlin.test.assertEquals(listOf("recebido.bin"), d.list()!!.toList())
    }
}
