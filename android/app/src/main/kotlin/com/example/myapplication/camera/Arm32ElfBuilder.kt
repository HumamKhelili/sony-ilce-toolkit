/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Pure-Kotlin ARM32 ELF32 wrapper and verified patch-offset helpers for
 * HumamKhelili/a7r3-ram-extension-menu (upstream @ 14108e6af05f4d2362d2b538cb6fdc114e3b24c3).
 */
package com.example.myapplication.camera

import java.nio.charset.StandardCharsets

object Arm32ElfBuilder {
    const val DEFAULT_ENTRY = 0x10100L
    const val HEADER_SIZE_BYTES = 256

    const val SHOW_HEX_SIZE_PID_MULTI = 1004
    const val SHOW_HEX_SIZE_PID_1DIGIT = 1000
    const val MEM_WRITER_SIZE_PID_MULTI = 1500
    const val MEM_WRITER_SIZE_PID_1DIGIT = 1496
    const val DLOPEN_STUB_SIZE = 528
    const val REMOTE_DLOPEN_SIZE = 988
    const val REMOTE_SVC_MMAP2_SIZE = 1345
    const val REMOTE_SVC_CACHEFLUSH_SIZE = 1309
    const val REMOTE_SVC_MUNMAP_SIZE = 1297

    val SHOW_HEX_PATH_RANGE = 0x03DC..0x03EB // 16-byte NUL-padded window
    val MEM_WRITER_PID_OFFSETS = intArrayOf(
        0x0588, 0x058C, 0x0594, 0x059C, 0x05A0, 0x05A4, 0x05A8, 0x05AC,
    )
    const val MEM_WRITER_PATH_OFFSET = 0x05CC // 16-byte NUL-padded window

    val REMOTE_DLOPEN_MOVW_OFFSETS = intArrayOf(
        0x0130, 0x0160, 0x01D4, 0x01F4, 0x021C, 0x0260, 0x0280, 0x02C0, 0x02EC, 0x0318, 0x0330,
    )
    const val REMOTE_DLOPEN_STACK_TOP_OFFSET = 0x03AC
    const val REMOTE_DLOPEN_STUB_ADDR_OFFSET = 0x03B0
    const val REMOTE_DLOPEN_TRAP_ADDR_OFFSET = 0x03B8

    val REMOTE_SVC_MMAP2_MOVW_OFFSETS = intArrayOf(
        0x0130, 0x0160, 0x0198, 0x01C8, 0x0254, 0x0278, 0x02A4, 0x02D0, 0x02FC, 0x032C, 0x034C, 0x038C, 0x0404, 0x0450, 0x0468,
    )
    const val REMOTE_SVC_MMAP2_SVC_OFFSET = 0x04E4
    const val REMOTE_SVC_MMAP2_ARG0_OFFSET = 0x04EC

    val REMOTE_SVC_CACHEFLUSH_MOVW_OFFSETS = intArrayOf(
        0x0130, 0x0160, 0x0198, 0x01C8, 0x023C, 0x0260, 0x028C, 0x02B8, 0x02E4, 0x0314, 0x0334, 0x0374, 0x03EC, 0x0438, 0x0450,
    )
    const val REMOTE_SVC_CACHEFLUSH_SVC_OFFSET = 0x04CC
    const val REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET = 0x04D4

    val REMOTE_SVC_MUNMAP_MOVW_OFFSETS = intArrayOf(
        0x0130, 0x0160, 0x0198, 0x01C8, 0x0234, 0x0258, 0x0284, 0x02B0, 0x02DC, 0x030C, 0x032C, 0x036C, 0x03E4, 0x0430, 0x0448,
    )
    const val REMOTE_SVC_MUNMAP_SVC_OFFSET = 0x04C4
    const val REMOTE_SVC_MUNMAP_ARG0_OFFSET = 0x04CC

    fun wrapArmElf(code: ByteArray, entry: Long = DEFAULT_ENTRY): ByteArray {
        val out = ByteArray(HEADER_SIZE_BYTES + code.size)
        out[0] = 0x7F
        out[1] = 'E'.code.toByte()
        out[2] = 'L'.code.toByte()
        out[3] = 'F'.code.toByte()
        out[4] = 1 // ELFCLASS32
        out[5] = 1 // ELFDATA2LSB
        out[6] = 1 // EV_CURRENT

        // <HHIIIIIHHHHHH at offset 16
        writeU16Le(out, 16, 2)          // ET_EXEC
        writeU16Le(out, 18, 40)         // EM_ARM
        writeU32Le(out, 20, 1L)         // EV_CURRENT
        writeU32Le(out, 24, entry)      // e_entry
        writeU32Le(out, 28, 52L)        // e_phoff
        writeU32Le(out, 32, 0L)         // e_shoff
        writeU32Le(out, 36, 0x05000000L)// EF_ARM_EABI_VER5
        writeU16Le(out, 40, 52)         // e_ehsize
        writeU16Le(out, 42, 32)         // e_phentsize
        writeU16Le(out, 44, 1)          // e_phnum

        // <8I PT_LOAD at offset 52
        writeU32Le(out, 52, 1L)                  // PT_LOAD
        writeU32Le(out, 56, HEADER_SIZE_BYTES.toLong()) // p_offset = 256
        writeU32Le(out, 60, entry)               // p_vaddr
        writeU32Le(out, 64, entry)               // p_paddr
        writeU32Le(out, 68, code.size.toLong())  // p_filesz
        writeU32Le(out, 72, code.size.toLong())  // p_memsz
        writeU32Le(out, 76, 7L)                  // PF_R | PF_W | PF_X
        writeU32Le(out, 80, 4096L)               // p_align

        code.copyInto(out, destinationOffset = HEADER_SIZE_BYTES)
        return out
    }

    fun patchArmMovwImm(oldWord: Long, imm: Int): Long {
        val masked = oldWord and 0xFFF0F000L
        val immHi = ((imm ushr 12) and 0xF).toLong() shl 16
        val immLo = (imm and 0xFFF).toLong()
        return masked or immHi or immLo
    }

    fun validateRemoteSvcGuards(pid: Int, svcAddr: Long) {
        require(pid in 2 until 32768) { "PID out of remote_svc range: $pid" }
        require(svcAddr in 0x10000L until 0x7FFFFFFCL && (svcAddr % 4L) == 0L) {
            "Invalid svcAddr for remote_svc: 0x${svcAddr.toString(16)}"
        }
    }

    fun patchShowHexFromTemplate(template: ByteArray, pid: Int): ByteArray {
        require(template.size == SHOW_HEX_SIZE_PID_MULTI) { "Unexpected show_hex template size: ${template.size}" }
        val out = template.copyOf()
        writeNulPaddedAscii(out, SHOW_HEX_PATH_RANGE.first, 16, "/proc/$pid/mem")
        return out
    }

    fun patchMemWriterFromTemplate(template: ByteArray, pid: Int): ByteArray {
        require(template.size == MEM_WRITER_SIZE_PID_MULTI) { "Unexpected mem_writer template size: ${template.size}" }
        val out = template.copyOf()
        for (off in MEM_WRITER_PID_OFFSETS) {
            writeU32Le(out, off, pid.toLong())
        }
        writeNulPaddedAscii(out, MEM_WRITER_PATH_OFFSET, 16, "/proc/$pid/mem")
        return out
    }

    fun patchRemoteDlopenFromTemplate(
        template: ByteArray,
        pid: Int,
        stackTop: Long? = null,
        stubAddr: Long? = null,
        trapAddr: Long? = null,
    ): ByteArray {
        require(template.size == REMOTE_DLOPEN_SIZE) { "Unexpected remote_dlopen template size: ${template.size}" }
        val out = template.copyOf()
        patchMovwOffsets(out, REMOTE_DLOPEN_MOVW_OFFSETS, pid)
        if (stackTop != null) writeU32Le(out, REMOTE_DLOPEN_STACK_TOP_OFFSET, stackTop)
        if (stubAddr != null) writeU32Le(out, REMOTE_DLOPEN_STUB_ADDR_OFFSET, stubAddr)
        if (trapAddr != null) writeU32Le(out, REMOTE_DLOPEN_TRAP_ADDR_OFFSET, trapAddr)
        return out
    }

    fun patchRemoteSvcMmap2FromTemplate(
        template: ByteArray,
        pid: Int,
        svcAddr: Long? = null,
        args: LongArray? = null,
    ): ByteArray {
        require(template.size == REMOTE_SVC_MMAP2_SIZE) { "Unexpected mmap2 template size: ${template.size}" }
        require(pid in 2 until 32768) { "PID out of remote_svc range: $pid" }
        if (svcAddr != null) validateRemoteSvcGuards(pid, svcAddr)
        if (args != null) require(args.size <= 6) { "mmap2 accepts at most 6 args, got ${args.size}" }
        val out = template.copyOf()
        patchMovwOffsets(out, REMOTE_SVC_MMAP2_MOVW_OFFSETS, pid)
        if (svcAddr != null) writeU32Le(out, REMOTE_SVC_MMAP2_SVC_OFFSET, svcAddr)
        if (args != null) {
            for (i in args.indices) {
                writeU32Le(out, REMOTE_SVC_MMAP2_ARG0_OFFSET + (i * 4), args[i])
            }
        }
        return out
    }

    fun patchRemoteSvcCacheflushFromTemplate(
        template: ByteArray,
        pid: Int,
        svcAddr: Long? = null,
        args: LongArray? = null,
    ): ByteArray {
        require(template.size == REMOTE_SVC_CACHEFLUSH_SIZE) { "Unexpected cacheflush template size: ${template.size}" }
        require(pid in 2 until 32768) { "PID out of remote_svc range: $pid" }
        if (svcAddr != null) validateRemoteSvcGuards(pid, svcAddr)
        if (args != null) require(args.size <= 3) { "cacheflush accepts at most 3 args, got ${args.size}" }
        val out = template.copyOf()
        patchMovwOffsets(out, REMOTE_SVC_CACHEFLUSH_MOVW_OFFSETS, pid)
        if (svcAddr != null) writeU32Le(out, REMOTE_SVC_CACHEFLUSH_SVC_OFFSET, svcAddr)
        if (args != null) {
            for (i in args.indices) {
                writeU32Le(out, REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + (i * 4), args[i])
            }
        }
        return out
    }

    fun patchRemoteSvcMunmapFromTemplate(
        template: ByteArray,
        pid: Int,
        svcAddr: Long? = null,
        args: LongArray? = null,
    ): ByteArray {
        require(template.size == REMOTE_SVC_MUNMAP_SIZE) { "Unexpected munmap template size: ${template.size}" }
        require(pid in 2 until 32768) { "PID out of remote_svc range: $pid" }
        if (svcAddr != null) validateRemoteSvcGuards(pid, svcAddr)
        if (args != null) require(args.size <= 2) { "munmap accepts at most 2 args, got ${args.size}" }
        val out = template.copyOf()
        patchMovwOffsets(out, REMOTE_SVC_MUNMAP_MOVW_OFFSETS, pid)
        if (svcAddr != null) writeU32Le(out, REMOTE_SVC_MUNMAP_SVC_OFFSET, svcAddr)
        if (args != null) {
            for (i in args.indices) {
                writeU32Le(out, REMOTE_SVC_MUNMAP_ARG0_OFFSET + (i * 4), args[i])
            }
        }
        return out
    }

    fun patchDlopenStubFromTemplate(
        template: ByteArray,
        stubBase: Long,
        dlopenAddr: Long,
        dlerrorAddr: Long,
        remoteSoPath: String,
    ): ByteArray {
        require(template.size == DLOPEN_STUB_SIZE) { "Unexpected dlopen_stub template size: ${template.size}" }
        val out = template.copyOf()
        writeU32Le(out, 0x0038, stubBase + 0x100L)
        writeU32Le(out, 0x003C, dlopenAddr)
        writeU32Le(out, 0x0040, stubBase + 0x200L)
        writeU32Le(out, 0x0044, dlerrorAddr)
        writeNulPaddedAscii(out, 0x0100, 0x100, remoteSoPath)
        for (i in 0 until 16) out[0x0200 + i] = 0
        return out
    }

    private fun patchMovwOffsets(dst: ByteArray, offsets: IntArray, pid: Int) {
        for (off in offsets) {
            val oldWord = M3Validation.readUint32Le(dst, off)
            writeU32Le(dst, off, patchArmMovwImm(oldWord, pid))
        }
    }

    private fun writeNulPaddedAscii(dst: ByteArray, offset: Int, width: Int, value: String) {
        val raw = value.toByteArray(StandardCharsets.US_ASCII)
        require(raw.size < width) { "ASCII value too long for $width-byte slot: '$value'" }
        for (i in 0 until width) dst[offset + i] = 0
        raw.copyInto(dst, destinationOffset = offset)
    }

    private fun writeU16Le(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeU32Le(dst: ByteArray, offset: Int, value: Long) {
        dst[offset] = (value and 0xFFL).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }
}
