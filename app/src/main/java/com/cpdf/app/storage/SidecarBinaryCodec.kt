package com.cpdf.app.storage

import com.cpdf.app.ink.InkStroke
import com.cpdf.app.model.PenType
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SidecarFormatException(message: String) : IOException(message)

object SidecarBinaryCodec {

    const val MAGIC: Int = 0x43504446 // "CPDF"
    const val FORMAT_VERSION: Short = 1
    const val HEADER_BYTES: Int = 16
    const val STROKE_HEADER_BYTES: Int = 30
    const val POINT_BYTES: Int = 16

    private const val MAX_STROKES_PER_PAGE = 50_000
    private const val MAX_POINTS_PER_STROKE = 500_000

    fun encodePage(pageIndex: Int, strokes: List<InkStroke>): ByteArray {
        require(pageIndex >= 0) { "pageIndex must be non-negative" }
        require(strokes.size <= MAX_STROKES_PER_PAGE) {
            "Stroke count exceeds limit: ${strokes.size}"
        }

        var totalBytes = HEADER_BYTES.toLong()
        for (i in strokes.indices) {
            val ptCount = strokes[i].pointCount
            require(ptCount in 1..MAX_POINTS_PER_STROKE) {
                "Invalid pointCount $ptCount on stroke $i"
            }
            totalBytes += STROKE_HEADER_BYTES + ptCount.toLong() * POINT_BYTES
        }
        require(totalBytes <= Int.MAX_VALUE) { "Encoded page exceeds max ByteArray size" }

        val buffer = ByteBuffer.allocate(totalBytes.toInt()).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(MAGIC)
        buffer.putShort(FORMAT_VERSION)
        buffer.putShort(0) // reserved flags
        buffer.putInt(pageIndex)
        buffer.putInt(strokes.size)

        for (i in strokes.indices) {
            val stroke = strokes[i]
            val ptCount = stroke.pointCount
            buffer.putLong(stroke.id)
            buffer.put(stroke.penType.ordinal.toByte())
            buffer.put(0.toByte()) // reserved
            buffer.putInt(stroke.colorArgb)
            buffer.putFloat(stroke.strokeWidthPt)
            buffer.putLong(stroke.startTimeMs)
            buffer.putInt(ptCount)

            val xs = stroke.xPoints
            val ys = stroke.yPoints
            val ps = stroke.pressures
            val ts = stroke.timestamps
            for (p in 0 until ptCount) {
                buffer.putFloat(xs[p])
                buffer.putFloat(ys[p])
                buffer.putFloat(ps[p])
                buffer.putFloat(ts[p])
            }
        }
        return buffer.array()
    }

    @Throws(IOException::class)
    fun writePage(pageIndex: Int, strokes: List<InkStroke>, out: OutputStream) {
        val bytes = encodePage(pageIndex, strokes)
        out.write(bytes)
    }

    @Throws(SidecarFormatException::class)
    fun decodePage(bytes: ByteArray, expectedPageIndex: Int = -1): List<InkStroke> {
        if (bytes.size < HEADER_BYTES) {
            throw SidecarFormatException("Truncated sidecar header (${bytes.size} bytes)")
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buffer.getInt()
        if (magic != MAGIC) {
            throw SidecarFormatException("Invalid magic: 0x${magic.toString(16)}")
        }

        val version = buffer.getShort()
        if (version != FORMAT_VERSION) {
            throw SidecarFormatException("Unsupported sidecar version: $version")
        }

        buffer.getShort() // flags (reserved for future versions)
        val pageIndex = buffer.getInt()
        if (pageIndex < 0) {
            throw SidecarFormatException("Negative pageIndex: $pageIndex")
        }
        if (expectedPageIndex >= 0 && pageIndex != expectedPageIndex) {
            throw SidecarFormatException(
                "Page index mismatch: expected $expectedPageIndex, found $pageIndex"
            )
        }

        val strokeCount = buffer.getInt()
        if (strokeCount < 0 || strokeCount > MAX_STROKES_PER_PAGE) {
            throw SidecarFormatException("Invalid strokeCount: $strokeCount")
        }
        if (strokeCount == 0) {
            return emptyList()
        }

        val penTypes = PenType.entries
        val result = ArrayList<InkStroke>(strokeCount)

        for (i in 0 until strokeCount) {
            if (buffer.remaining() < STROKE_HEADER_BYTES) {
                throw SidecarFormatException("Truncated stroke header at index $i")
            }
            val id = buffer.getLong()
            val penOrdinal = buffer.get().toInt() and 0xFF
            buffer.get() // reserved
            val penType = penTypes.getOrElse(penOrdinal) { PenType.BALLPOINT }
            val colorArgb = buffer.getInt()
            val strokeWidthPt = buffer.getFloat()
            val startTimeMs = buffer.getLong()
            val pointCount = buffer.getInt()

            if (pointCount <= 0 || pointCount > MAX_POINTS_PER_STROKE) {
                throw SidecarFormatException("Invalid pointCount $pointCount at stroke $i")
            }
            if (!strokeWidthPt.isFinite() || strokeWidthPt <= 0f) {
                throw SidecarFormatException("Invalid strokeWidthPt $strokeWidthPt at stroke $i")
            }

            val requiredBytes = pointCount.toLong() * POINT_BYTES
            if (buffer.remaining().toLong() < requiredBytes) {
                throw SidecarFormatException(
                    "Truncated point payload at stroke $i: need $requiredBytes, have ${buffer.remaining()}"
                )
            }

            val xs = FloatArray(pointCount)
            val ys = FloatArray(pointCount)
            val ps = FloatArray(pointCount)
            val ts = FloatArray(pointCount)

            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY

            for (p in 0 until pointCount) {
                val x = buffer.getFloat()
                val y = buffer.getFloat()
                val pr = buffer.getFloat()
                val tm = buffer.getFloat()
                if (!x.isFinite() || !y.isFinite() || !pr.isFinite() || !tm.isFinite()) {
                    throw SidecarFormatException("Non-finite float value at stroke $i point $p")
                }
                xs[p] = x
                ys[p] = y
                ps[p] = pr
                ts[p] = tm
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }

            result.add(
                InkStroke(
                    id = id,
                    pageIndex = pageIndex,
                    penType = penType,
                    colorArgb = colorArgb,
                    strokeWidthPt = strokeWidthPt,
                    startTimeMs = startTimeMs,
                    xPoints = xs,
                    yPoints = ys,
                    pressures = ps,
                    timestamps = ts,
                    pointCount = pointCount,
                    minX = minX,
                    minY = minY,
                    maxX = maxX,
                    maxY = maxY
                )
            )
        }

        return result
    }

    @Throws(IOException::class)
    fun readPage(input: InputStream, expectedPageIndex: Int = -1): List<InkStroke> {
        val baos = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = input.read(chunk)
            if (read <= 0) break
            baos.write(chunk, 0, read)
        }
        return decodePage(baos.toByteArray(), expectedPageIndex)
    }
}
