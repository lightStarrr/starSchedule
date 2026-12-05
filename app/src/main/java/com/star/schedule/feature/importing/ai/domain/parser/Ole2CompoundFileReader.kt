package com.star.schedule.feature.importing.ai.domain.parser

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * 纯 Kotlin 微软复合文档（OLE2 / Compound File Binary, `[MS-CFB]`）只读解析器。
 *
 * 支持 v3（512B 扇区）与 v4（4096B 扇区）容器、DIFAT 扩展链、FAT 常规流与 MiniFAT 微流提取，
 * 内置扇区环路检测与单流体积上限保护，供旧版二进制 `.xls`（BIFF）与 `.doc`（Word 97–2003）共用。
 */
internal class Ole2CompoundFile private constructor(
    private val rawBytes: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniSectorCutoff: Int,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val miniStreamBytes: ByteArray,
    private val entries: List<DirectoryEntry>,
) {

    internal data class DirectoryEntry(
        val name: String,
        val objectType: Int,
        val startSector: Int,
        val size: Long,
    )

    val streamNames: List<String>
        get() = entries.filter { it.objectType == OBJ_TYPE_STREAM }.map { it.name }

    fun hasStream(vararg candidateNames: String): Boolean =
        findStreamEntry(*candidateNames) != null

    fun readStream(
        vararg candidateNames: String,
        maxBytes: Int = DocumentParserLimits.MAX_ZIP_ENTRY_BYTES,
    ): ByteArray? {
        val entry = findStreamEntry(*candidateNames) ?: return null
        if (entry.size <= 0L) return ByteArray(0)
        if (entry.size > maxBytes.toLong()) {
            throw ZipSizeLimitExceededException(
                "OLE2 内部流「${entry.name}」大小超过安全上限（${maxBytes / (1024 * 1024)} MiB）",
            )
        }
        val targetSize = entry.size.toInt()
        return if (targetSize < miniSectorCutoff && miniStreamBytes.isNotEmpty()) {
            readMiniChain(
                startMiniSector = entry.startSector,
                expectedSize = targetSize,
                maxBytes = maxBytes,
            )
        } else {
            readRegularChain(
                rawBytes = rawBytes,
                sectorSize = sectorSize,
                fat = fat,
                startSector = entry.startSector,
                expectedSize = targetSize,
                maxBytes = maxBytes,
            )
        }
    }

    private fun findStreamEntry(vararg candidateNames: String): DirectoryEntry? {
        for (candidate in candidateNames) {
            val matched = entries.firstOrNull { entry ->
                entry.objectType == OBJ_TYPE_STREAM &&
                    entry.name.equals(candidate, ignoreCase = true)
            }
            if (matched != null) return matched
        }
        return null
    }

    private fun readMiniChain(
        startMiniSector: Int,
        expectedSize: Int,
        maxBytes: Int,
    ): ByteArray {
        val limit = expectedSize.coerceAtMost(maxBytes)
        val out = ByteArrayOutputStream(limit.coerceAtMost(65536))
        val totalMiniSectors = miniStreamBytes.size / miniSectorSize
        val visited = HashSet<Int>()
        var cur = startMiniSector
        var remaining = limit

        while (cur >= 0 && remaining > 0) {
            if (cur >= totalMiniSectors || !visited.add(cur)) break
            val byteOffset = cur * miniSectorSize
            val toCopy = minOf(miniSectorSize, remaining, miniStreamBytes.size - byteOffset)
            if (toCopy <= 0) break
            out.write(miniStreamBytes, byteOffset, toCopy)
            remaining -= toCopy
            cur = if (cur in miniFat.indices) miniFat[cur] else END_OF_CHAIN
        }
        return out.toByteArray()
    }

    companion object {
        private const val HEADER_SIZE = 512
        private const val END_OF_CHAIN = -2
        private const val FREE_SECT = -1
        private const val OBJ_TYPE_STREAM = 2
        private const val OBJ_TYPE_ROOT = 5
        private const val MAX_DIRECTORY_BYTES = 2 * 1024 * 1024
        private const val MAX_MINISTREAM_BYTES = 8 * 1024 * 1024

        fun open(bytes: ByteArray): Ole2CompoundFile? {
            if (bytes.size < HEADER_SIZE || !hasMagic(bytes)) return null

            val sectorShift = bytes.u16le(30)
            if (sectorShift != 9 && sectorShift != 12) return null
            val sectorSize = 1 shl sectorShift

            val miniSectorShift = bytes.u16le(32)
            if (miniSectorShift !in 4 until sectorShift) return null
            val miniSectorSize = 1 shl miniSectorShift

            val numFatSectors = bytes.s32le(44)
            val firstDirSector = bytes.s32le(48)
            val miniSectorCutoff = bytes.s32le(56).let { if (it > 0) it else 4096 }
            val firstMiniFatSector = bytes.s32le(60)
            val numMiniFatSectors = bytes.s32le(64)
            val firstDifatSector = bytes.s32le(68)
            val numDifatSectors = bytes.s32le(72)

            if (numFatSectors <= 0 || firstDirSector < 0) return null
            val totalFileSectors = ((bytes.size - sectorSize).coerceAtLeast(0)) / sectorSize
            if (totalFileSectors <= 0) return null

            // 1) 组装 DIFAT 列表（头部前 109 项 + 外部 DIFAT 扇区链）
            val fatSectorIds = ArrayList<Int>(numFatSectors.coerceAtMost(4096))
            for (i in 0 until 109) {
                if (fatSectorIds.size >= numFatSectors) break
                val secId = bytes.s32le(76 + i * 4)
                if (secId >= 0) {
                    fatSectorIds += secId
                }
            }

            if (numDifatSectors > 0 && firstDifatSector >= 0 && fatSectorIds.size < numFatSectors) {
                val entriesPerDifat = (sectorSize / 4) - 1
                val visitedDifat = HashSet<Int>()
                var difatSec = firstDifatSector
                var steps = 0
                while (
                    difatSec in 0 until totalFileSectors &&
                    steps < numDifatSectors &&
                    fatSectorIds.size < numFatSectors &&
                    visitedDifat.add(difatSec)
                ) {
                    val base = sectorOffset(difatSec, sectorSize)
                    if (base + sectorSize > bytes.size) break
                    for (k in 0 until entriesPerDifat) {
                        if (fatSectorIds.size >= numFatSectors) break
                        val secId = bytes.s32le(base + k * 4)
                        if (secId >= 0) {
                            fatSectorIds += secId
                        }
                    }
                    difatSec = bytes.s32le(base + entriesPerDifat * 4)
                    steps++
                }
            }
            if (fatSectorIds.isEmpty()) return null

            // 2) 读取完整 FAT 表
            val intsPerSector = sectorSize / 4
            val fat = IntArray(fatSectorIds.size * intsPerSector) { FREE_SECT }
            fatSectorIds.forEachIndexed { idx, secId ->
                if (secId in 0 until totalFileSectors) {
                    val base = sectorOffset(secId, sectorSize)
                    val availBytes = (bytes.size - base).coerceAtLeast(0)
                    val count = minOf(intsPerSector, availBytes / 4)
                    for (j in 0 until count) {
                        fat[idx * intsPerSector + j] = bytes.s32le(base + j * 4)
                    }
                }
            }

            // 3) 读取目录流并解析 128 字节目录项
            val dirBytes = readRegularChain(
                rawBytes = bytes,
                sectorSize = sectorSize,
                fat = fat,
                startSector = firstDirSector,
                expectedSize = null,
                maxBytes = MAX_DIRECTORY_BYTES,
            )
            if (dirBytes.size < 128) return null

            val entries = ArrayList<DirectoryEntry>(dirBytes.size / 128)
            var offset = 0
            while (offset + 128 <= dirBytes.size) {
                val objType = dirBytes[offset + 66].toInt() and 0xFF
                val nameByteLen = dirBytes.u16le(offset + 64)
                if (objType != 0 && nameByteLen >= 2) {
                    val cleanByteLen = (nameByteLen - 2).coerceIn(0, 62)
                    val rawName = if (cleanByteLen > 0) {
                        String(dirBytes, offset, cleanByteLen, StandardCharsets.UTF_16LE)
                    } else {
                        ""
                    }
                    val trimmedName = rawName.trim { it <= '\u001F' || it == '\u0000' }
                    val startSec = dirBytes.s32le(offset + 116)
                    // [MS-CFB] §2.6.4：v3 (512B 扇区) 高 32 位可能残留脏字节，必须只取低 32 位无符号值
                    val streamSize = if (sectorSize == 512) {
                        dirBytes.u32le(offset + 120)
                    } else {
                        dirBytes.s64le(offset + 120).coerceAtLeast(0L)
                    }
                    entries += DirectoryEntry(
                        name = trimmedName.ifEmpty { rawName.trim('\u0000') },
                        objectType = objType,
                        startSector = startSec,
                        size = streamSize,
                    )
                }
                offset += 128
            }
            if (entries.isEmpty()) return null

            // 4) 读取 MiniFAT 与 Root Entry 的 MiniStream 容器
            val miniFatBytes = if (firstMiniFatSector >= 0 && numMiniFatSectors > 0) {
                readRegularChain(
                    rawBytes = bytes,
                    sectorSize = sectorSize,
                    fat = fat,
                    startSector = firstMiniFatSector,
                    expectedSize = numMiniFatSectors * sectorSize,
                    maxBytes = MAX_DIRECTORY_BYTES,
                )
            } else {
                ByteArray(0)
            }
            val miniFat = IntArray(miniFatBytes.size / 4) { idx ->
                miniFatBytes.s32le(idx * 4)
            }

            val rootEntry = entries.firstOrNull { it.objectType == OBJ_TYPE_ROOT }
            val miniStreamBytes = if (rootEntry != null && rootEntry.startSector >= 0 && rootEntry.size > 0L) {
                readRegularChain(
                    rawBytes = bytes,
                    sectorSize = sectorSize,
                    fat = fat,
                    startSector = rootEntry.startSector,
                    expectedSize = rootEntry.size.coerceAtMost(MAX_MINISTREAM_BYTES.toLong()).toInt(),
                    maxBytes = MAX_MINISTREAM_BYTES,
                )
            } else {
                ByteArray(0)
            }

            return Ole2CompoundFile(
                rawBytes = bytes,
                sectorSize = sectorSize,
                miniSectorSize = miniSectorSize,
                miniSectorCutoff = miniSectorCutoff,
                fat = fat,
                miniFat = miniFat,
                miniStreamBytes = miniStreamBytes,
                entries = entries,
            )
        }

        fun hasMagic(bytes: ByteArray): Boolean =
            bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() &&
                bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() &&
                bytes[3] == 0xE0.toByte() &&
                bytes[4] == 0xA1.toByte() &&
                bytes[5] == 0xB1.toByte() &&
                bytes[6] == 0x1A.toByte() &&
                bytes[7] == 0xE1.toByte()

        private fun sectorOffset(sectorId: Int, sectorSize: Int): Int =
            ((sectorId.toLong() + 1L) * sectorSize.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        private fun readRegularChain(
            rawBytes: ByteArray,
            sectorSize: Int,
            fat: IntArray,
            startSector: Int,
            expectedSize: Int?,
            maxBytes: Int,
        ): ByteArray {
            if (startSector < 0) return ByteArray(0)
            val totalFileSectors = ((rawBytes.size - sectorSize).coerceAtLeast(0)) / sectorSize
            val targetCap = expectedSize?.coerceAtMost(maxBytes) ?: maxBytes
            val initialCap = (expectedSize ?: (sectorSize * 4)).coerceIn(sectorSize, 65536)
            val out = ByteArrayOutputStream(initialCap)
            val visited = HashSet<Int>()

            var cur = startSector
            var remaining = targetCap
            while (cur in 0 until totalFileSectors && remaining > 0) {
                if (!visited.add(cur)) break
                val byteOff = sectorOffset(cur, sectorSize)
                if (byteOff >= rawBytes.size) break
                val toCopy = minOf(sectorSize, remaining, rawBytes.size - byteOff)
                if (toCopy <= 0) break
                out.write(rawBytes, byteOff, toCopy)
                remaining -= toCopy
                cur = if (cur in fat.indices) fat[cur] else END_OF_CHAIN
            }
            return out.toByteArray()
        }
    }
}

internal fun ByteArray.u16le(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8)

internal fun ByteArray.s16le(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        (this[offset + 1].toInt() shl 8)

internal fun ByteArray.s32le(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8) or
        ((this[offset + 2].toInt() and 0xFF) shl 16) or
        (this[offset + 3].toInt() shl 24)

internal fun ByteArray.u32le(offset: Int): Long =
    s32le(offset).toLong() and 0xFFFFFFFFL

internal fun ByteArray.s64le(offset: Int): Long =
    u32le(offset) or (s32le(offset + 4).toLong() shl 32)
