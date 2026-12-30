package com.magicalathlete.p2p.ar

import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Recognizes a conventional white die with dark circular pips. Ambiguous
 * frames are rejected; the caller performs temporal stability confirmation.
 */
internal class PhysicalDiceRecognizer {
    data class Detection(val value: Int, val centerX: Double, val centerY: Double, val size: Double, val confidence: Double)

    fun detect(gray: Mat): Detection? {
        if (gray.empty() || gray.cols() < 160 || gray.rows() < 120) return null
        val blurred = Mat()
        val bright = Mat()
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
            Imgproc.threshold(blurred, bright, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
            Imgproc.findContours(bright, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            val frameArea = gray.cols().toDouble() * gray.rows().toDouble()
            var best: Detection? = null
            for (contour in contours) {
                val area = Imgproc.contourArea(contour)
                if (area < frameArea * 0.002 || area > frameArea * 0.22) continue
                val curve = MatOfPoint2f(*contour.toArray())
                val polygon = MatOfPoint2f()
                val polygonPoints = MatOfPoint()
                try {
                    val perimeter = Imgproc.arcLength(curve, true)
                    if (perimeter <= 0.0) continue
                    Imgproc.approxPolyDP(curve, polygon, perimeter * 0.035, true)
                    val points = polygon.toArray()
                    if (points.size != 4) continue
                    polygonPoints.fromArray(*points)
                    if (!Imgproc.isContourConvex(polygonPoints)) continue
                    val edges = points.indices.map { i ->
                        val a = points[i]; val b = points[(i + 1) % points.size]
                        hypot(a.x - b.x, a.y - b.y)
                    }
                    val shortEdge = edges.minOrNull() ?: continue
                    val longEdge = edges.maxOrNull() ?: continue
                    if (shortEdge < 38.0 || longEdge / shortEdge > 1.38) continue
                    val cx = points.map { it.x }.average()
                    val cy = points.map { it.y }.average()
                    val ordered = orderCorners(points) ?: continue
                    val face = rectifyFace(blurred, ordered) ?: continue
                    val (pips, pipScore) = countPips(face)
                    face.release()
                    if (pips !in 1..6) continue
                    val confidence = (0.58 * (shortEdge / longEdge) + 0.42 * pipScore).coerceIn(0.0, 1.0)
                    if (confidence < 0.68) continue
                    val candidate = Detection(pips, cx, cy, (shortEdge + longEdge) / 2.0, confidence)
                    if (best == null || candidate.confidence > best.confidence) best = candidate
                } finally {
                    curve.release(); polygon.release(); polygonPoints.release()
                }
            }
            return best
        } catch (_: Exception) {
            return null
        } finally {
            contours.forEach { it.release() }
            blurred.release(); bright.release(); hierarchy.release()
        }
    }

    private fun orderCorners(points: Array<Point>): Array<Point>? {
        if (points.size != 4) return null
        val cx = points.map { it.x }.average()
        val cy = points.map { it.y }.average()
        val aroundCenter = points.sortedBy { atan2(it.y - cy, it.x - cx) }
        val start = aroundCenter.indices.minByOrNull { i ->
            aroundCenter[i].x + aroundCenter[i].y
        } ?: return null
        return Array(4) { offset -> aroundCenter[(start + offset) % 4] }
    }

    private fun rectifyFace(source: Mat, corners: Array<Point>): Mat? {
        val cx = corners.map { it.x }.average()
        val cy = corners.map { it.y }.average()
        val inset = corners.map { Point(cx + (it.x - cx) * 0.82, cy + (it.y - cy) * 0.82) }
        val from = MatOfPoint2f(*inset.toTypedArray())
        val to = MatOfPoint2f(Point(0.0,0.0), Point(159.0,0.0), Point(159.0,159.0), Point(0.0,159.0))
        val transform = Imgproc.getPerspectiveTransform(from, to)
        val result = Mat()
        try {
            Imgproc.warpPerspective(source, result, transform, Size(160.0,160.0))
            return result
        } catch (_: Exception) {
            result.release()
            return null
        } finally {
            from.release(); to.release(); transform.release()
        }
    }

    private fun countPips(face: Mat): Pair<Int, Double> {
        val binary = Mat()
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Imgproc.GaussianBlur(face, face, Size(3.0,3.0), 0.0)
            Imgproc.threshold(face, binary, 0.0, 255.0, Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU)
            Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            val pips = contours.mapNotNull { contour ->
                val area = Imgproc.contourArea(contour)
                if (area < 18.0 || area > 1150.0) return@mapNotNull null
                val curve = MatOfPoint2f(*contour.toArray())
                val perimeter = try { Imgproc.arcLength(curve, true) } finally { curve.release() }
                if (perimeter <= 0.0) return@mapNotNull null
                val circularity = 4.0 * Math.PI * area / (perimeter * perimeter)
                if (circularity < 0.48) return@mapNotNull null
                val moments = Imgproc.moments(contour)
                if (moments.m00 == 0.0) return@mapNotNull null
                val x = moments.m10 / moments.m00
                val y = moments.m01 / moments.m00
                if (x !in 10.0..150.0 || y !in 10.0..150.0) return@mapNotNull null
                circularity.coerceIn(0.0,1.0)
            }
            if (pips.size !in 1..6) return pips.size to 0.0
            return pips.size to pips.average()
        } finally {
            contours.forEach { it.release() }
            binary.release(); hierarchy.release()
        }
    }
}
