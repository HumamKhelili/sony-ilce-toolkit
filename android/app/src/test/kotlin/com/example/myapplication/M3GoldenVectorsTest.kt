package com.example.myapplication

import com.example.myapplication.camera.Arm32ElfBuilder
import com.example.myapplication.camera.M3Validation
import com.example.myapplication.camera.SenserFileTransfer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.charset.StandardCharsets

class M3GoldenVectorsTest {

    private data class GoldenEntry(val size: Int, val sha256: String, val hex: String)

    private fun extractStringField(obj: String, key: String): String? {
        val m = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(obj) ?: return null
        return m.groupValues[1].replace("\\s+".toRegex(), "")
    }

    private fun extractIntField(obj: String, key: String): Int? {
        val m = Regex("\"$key\"\\s*:\\s*(\\d+)").find(obj) ?: return null
        return m.groupValues[1].toInt()
    }

    private fun loadVectors(): Map<String, GoldenEntry> {
        val stream = javaClass.classLoader?.getResourceAsStream("m3_golden_vectors.json")
            ?: throw AssertionError("m3_golden_vectors.json not found on test classpath")
        val json = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

        val vectorsKeyIdx = json.indexOf("\"vectors\"")
        if (vectorsKeyIdx < 0) {
            throw AssertionError("Missing \"vectors\" key in m3_golden_vectors.json")
        }
        val objStart = json.indexOf('{', vectorsKeyIdx + "\"vectors\"".length)
        if (objStart < 0) {
            throw AssertionError("Missing '{' for \"vectors\" object in m3_golden_vectors.json")
        }

        // Walk balanced braces to isolate the vectors object.
        var depth = 0
        var inString = false
        var escaped = false
        var objEnd = -1
        for (i in objStart until json.length) {
            val c = json[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        objEnd = i
                        break
                    }
                }
            }
        }
        if (objEnd < 0) {
            throw AssertionError("Unterminated \"vectors\" object in m3_golden_vectors.json")
        }

        val vectorsBody = json.substring(objStart + 1, objEnd)
        val map = LinkedHashMap<String, GoldenEntry>()
        val keyRegex = Regex("\"([a-z0-9_]+)\"\\s*:\\s*\\{")
        var cursor = 0
        while (cursor < vectorsBody.length) {
            val km = keyRegex.find(vectorsBody, cursor) ?: break
            val name = km.groupValues[1]
            val entryStart = km.range.last // index of '{'
            var d = 0
            var str = false
            var esc = false
            var entryEnd = -1
            for (i in entryStart until vectorsBody.length) {
                val c = vectorsBody[i]
                if (esc) { esc = false; continue }
                if (c == '\\' && str) { esc = true; continue }
                if (c == '"') { str = !str; continue }
                if (!str) {
                    if (c == '{') d++
                    else if (c == '}') {
                        d--
                        if (d == 0) {
                            entryEnd = i
                            break
                        }
                    }
                }
            }
            if (entryEnd < 0) break
            val entryBody = vectorsBody.substring(entryStart + 1, entryEnd)
            val size = extractIntField(entryBody, "size")
            val sha256 = extractStringField(entryBody, "sha256")
            val hex = extractStringField(entryBody, "hex")
            if (size != null && sha256 != null && hex != null) {
                map[name] = GoldenEntry(
                    size = size,
                    sha256 = sha256.uppercase(),
                    hex = hex.lowercase(),
                )
            }
            cursor = entryEnd + 1
        }
        return map
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Odd hex length: ${hex.length}" }
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun all15GoldenVectorsMatchSizeAndSha256() {
        val vectors = loadVectors()
        val expected = mapOf(
            "wrap_arm_elf_bx_lr" to Pair(260, "5641B4184CEFF9B085CA51E49D998EFE71CCC4129C28DC1D2ED5DF55FAF00651"),
            "show_hex_pid158" to Pair(1004, "833A6464B271B3547B2BA8AD43B530EEF08C6A875219A7EB8D6B0860C403BD3E"),
            "show_hex_pid1234" to Pair(1004, "681C92D1429928658434F6004328470423AA76DBB0414BAD7B15140357142954"),
            "mem_writer_pid158" to Pair(1500, "971F00604127987072D4F81C1045F79F177629636778CE4474D01A528FC75725"),
            "mem_writer_pid1234" to Pair(1500, "C1B6F375A9AE53E4879572BBA71D900C396C7EF85EB317A6C21693A535291C8A"),
            "remote_svc_mmap2_pid158" to Pair(1345, "6B5E8F771A7A9E686B5A82216834F9CB6D669A62F578EA244DF9E1CD0A2377DA"),
            "remote_svc_mmap2_pid1234" to Pair(1345, "2FDC030AFC8344B7377945F023EEEE115840488F87F918EDF5AEBF50B1E33A6D"),
            "remote_svc_cacheflush_pid158" to Pair(1309, "89DAC826F7E745C005003E3EF2B3388B5BC686BC3C869D932E3C0A2CFEEC5256"),
            "remote_svc_munmap_pid158" to Pair(1297, "39534930066E735C16E982B44E8386A5BC44314904F89644B9D16DDE7592EB33"),
            "dlopen_stub_slot1" to Pair(528, "237C5CDCA98CCAC3136FC0162C0A82F0716F254A5F04C27660FAB6EFAFD904C2"),
            "dlopen_stub_slot2" to Pair(528, "C8C74D60E6AA4027C2B368303AC61678F3DD9B919927502483086E23FC430344"),
            "remote_dlopen_pid158" to Pair(988, "BAA04D5CC003CF003731D4E8011B28F045DCAB0799E82A47B60CA9467F1DF11F"),
            "remote_dlopen_pid1234" to Pair(988, "B20E685F341185F8702391F44C8CC0CF74C740FC924EE436EFF1DE0733A5D54A"),
            "senser_write_mod0_len20" to Pair(48, "7C3E508D149F1F5FF433A2579E850EB8F627F36D8E983E6EAEC3BCC5B1C96DA6"),
            "senser_write_mod2_len22" to Pair(44, "48A878DA227CCD96A298239E69AC9383F575B3048CC3B0B831CA170627C3E14F"),
        )
        assertEquals("Parsed vector keys: ${vectors.keys}", expected.keys, vectors.keys)
        for ((name, pair) in expected) {
            val entry = vectors[name]
            assertNotNull("Missing vector $name", entry)
            val bytes = hexToBytes(entry!!.hex)
            assertEquals("$name size", pair.first, bytes.size)
            assertEquals("$name sha256", pair.second, M3Validation.sha256HexUpper(bytes))
        }
    }

    @Test
    fun wrapArmElfMatchesBxLrGolden() {
        val vectors = loadVectors()
        val entry = vectors["wrap_arm_elf_bx_lr"]
        assertNotNull("Missing wrap_arm_elf_bx_lr; parsed=${vectors.keys}", entry)
        val expected = hexToBytes(entry!!.hex)
        val bxLr = byteArrayOf(0x1E, 0xFF.toByte(), 0x2F, 0xE1.toByte())
        val actual = Arm32ElfBuilder.wrapArmElf(bxLr)
        assertArrayEquals(expected, actual)
    }

    @Test
    fun elfTemplatePatchersMatchPid1234Goldens() {
        val vectors = loadVectors()

        val showHex158 = hexToBytes(vectors.getValue("show_hex_pid158").hex)
        val showHex1234Expected = hexToBytes(vectors.getValue("show_hex_pid1234").hex)
        assertArrayEquals(showHex1234Expected, Arm32ElfBuilder.patchShowHexFromTemplate(showHex158, 1234))

        val memWriter158 = hexToBytes(vectors.getValue("mem_writer_pid158").hex)
        val memWriter1234Expected = hexToBytes(vectors.getValue("mem_writer_pid1234").hex)
        assertArrayEquals(memWriter1234Expected, Arm32ElfBuilder.patchMemWriterFromTemplate(memWriter158, 1234))

        val mmap2Pid158 = hexToBytes(vectors.getValue("remote_svc_mmap2_pid158").hex)
        val mmap2Pid1234Expected = hexToBytes(vectors.getValue("remote_svc_mmap2_pid1234").hex)
        assertArrayEquals(
            mmap2Pid1234Expected,
            Arm32ElfBuilder.patchRemoteSvcMmap2FromTemplate(
                mmap2Pid158,
                1234,
                svcAddr = 0x042dd000L,
                args = longArrayOf(0L, 0x10000L, 7L, 0x22L, 0xFFFFFFFFL, 0L),
            ),
        )

        val dlopenPid158 = hexToBytes(vectors.getValue("remote_dlopen_pid158").hex)
        val dlopenPid1234Expected = hexToBytes(vectors.getValue("remote_dlopen_pid1234").hex)
        assertArrayEquals(
            dlopenPid1234Expected,
            Arm32ElfBuilder.patchRemoteDlopenFromTemplate(
                dlopenPid158,
                1234,
                stackTop = 0x12354800L,
                stubAddr = 0x12345000L,
                trapAddr = 0x12345034L,
            ),
        )
    }

    @Test
    fun senserFileTransferMatchesPaddingGoldens() {
        val vectors = loadVectors()
        val mod0Expected = hexToBytes(vectors.getValue("senser_write_mod0_len20").hex)
        val mod2Expected = hexToBytes(vectors.getValue("senser_write_mod2_len22").hex)

        val stubData0 = hexToBytes("7f454c4601010100")
        val frame0 = SenserFileTransfer.buildWriteFrame("/tmp_bt/addon_ram.so", stubData0, sequence = 1)
        assertEquals(2, frame0.nextSequence)
        assertArrayEquals(mod0Expected, frame0.toWireBytes())

        val stubData2 = hexToBytes("deadbeef")
        val frame2 = SenserFileTransfer.buildWriteFrame("/tmp_bt/addon_ram_2.so", stubData2, sequence = 2)
        assertEquals(3, frame2.nextSequence)
        assertArrayEquals(mod2Expected, frame2.toWireBytes())
    }

    @Test
    fun cacheflushAndMunmapPatchersRoundTripAndMutateSafely() {
        val vectors = loadVectors()

        // 1. remote_svc_cacheflush_pid158 exact round-trip + mutation + 61-byte tail preservation
        val cf158 = hexToBytes(vectors.getValue("remote_svc_cacheflush_pid158").hex)
        val cfRoundTrip = Arm32ElfBuilder.patchRemoteSvcCacheflushFromTemplate(
            template = cf158,
            pid = 158,
            svcAddr = 0x042DCF78L,
            args = longArrayOf(0x15B00000L, 0x15B01000L, 0L),
        )
        assertArrayEquals(cf158, cfRoundTrip)

        val cfMut = Arm32ElfBuilder.patchRemoteSvcCacheflushFromTemplate(
            template = cf158,
            pid = 1234,
            svcAddr = 0x05024F78L,
            args = longArrayOf(0x16000000L, 0x16001000L, 0L),
        )
        assertEquals(0x05024F78L, M3Validation.readUint32Le(cfMut, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_SVC_OFFSET))
        assertEquals(0x16000000L, M3Validation.readUint32Le(cfMut, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET))
        assertEquals(0x16001000L, M3Validation.readUint32Le(cfMut, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + 4))
        assertEquals(0L, M3Validation.readUint32Le(cfMut, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + 8))
        for (off in Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_MOVW_OFFSETS) {
            val oldW = M3Validation.readUint32Le(cf158, off)
            val newW = M3Validation.readUint32Le(cfMut, off)
            org.junit.Assert.assertNotEquals("cacheflush MOVW @ 0x${off.toString(16)}", oldW, newW)
            assertEquals(Arm32ElfBuilder.patchArmMovwImm(oldW, 1234), newW)
        }
        val cfTailStart = Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + 12
        assertArrayEquals(cf158.copyOfRange(cfTailStart, cf158.size), cfMut.copyOfRange(cfTailStart, cfMut.size))

        // 2. remote_svc_munmap_pid158 exact round-trip + mutation + 61-byte tail preservation
        val mu158 = hexToBytes(vectors.getValue("remote_svc_munmap_pid158").hex)
        val muRoundTrip = Arm32ElfBuilder.patchRemoteSvcMunmapFromTemplate(
            template = mu158,
            pid = 158,
            svcAddr = 0x042DCF78L,
            args = longArrayOf(0x15B00000L, 0x00010000L),
        )
        assertArrayEquals(mu158, muRoundTrip)

        val muMut = Arm32ElfBuilder.patchRemoteSvcMunmapFromTemplate(
            template = mu158,
            pid = 1234,
            svcAddr = 0x05024F78L,
            args = longArrayOf(0x16000000L, 0x00020000L),
        )
        assertEquals(0x05024F78L, M3Validation.readUint32Le(muMut, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_SVC_OFFSET))
        assertEquals(0x16000000L, M3Validation.readUint32Le(muMut, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_ARG0_OFFSET))
        assertEquals(0x00020000L, M3Validation.readUint32Le(muMut, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_ARG0_OFFSET + 4))
        for (off in Arm32ElfBuilder.REMOTE_SVC_MUNMAP_MOVW_OFFSETS) {
            val oldW = M3Validation.readUint32Le(mu158, off)
            val newW = M3Validation.readUint32Le(muMut, off)
            org.junit.Assert.assertNotEquals("munmap MOVW @ 0x${off.toString(16)}", oldW, newW)
            assertEquals(Arm32ElfBuilder.patchArmMovwImm(oldW, 1234), newW)
        }
        val muTailStart = Arm32ElfBuilder.REMOTE_SVC_MUNMAP_ARG0_OFFSET + 8
        assertArrayEquals(mu158.copyOfRange(muTailStart, mu158.size), muMut.copyOfRange(muTailStart, muMut.size))

        // 3. Arg-count guard checks (prevent overwriting the 61-byte trailer)
        var cfRejected = false
        try {
            Arm32ElfBuilder.patchRemoteSvcCacheflushFromTemplate(cf158, 158, args = longArrayOf(1L, 2L, 3L, 4L))
        } catch (_: IllegalArgumentException) { cfRejected = true }
        org.junit.Assert.assertTrue("Expected cacheflush to reject 4 args", cfRejected)

        var muRejected = false
        try {
            Arm32ElfBuilder.patchRemoteSvcMunmapFromTemplate(mu158, 158, args = longArrayOf(1L, 2L, 3L))
        } catch (_: IllegalArgumentException) { muRejected = true }
        org.junit.Assert.assertTrue("Expected munmap to reject 3 args", muRejected)
    }
}