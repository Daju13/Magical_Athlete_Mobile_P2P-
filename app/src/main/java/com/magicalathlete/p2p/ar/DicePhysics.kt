package com.magicalathlete.p2p.ar

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Lightweight, renderer-independent rigid-body simulation for the AR dice.
 *
 * Coordinates are camera/world coordinates supplied by the caller. The die is
 * simulated against one infinite plane only; it intentionally has no collision
 * response against the board mesh, runner, or any other scene object.
 *
 * The renderer should call launch(), then step() once per frame. When isSettled
 * becomes true, topFaceValue() returns the value on the upper face.
 */
internal class DicePhysics(
    private val halfExtent: Float = 0.012f,
    private val gravity: Float = 9.81f,
    private val restitution: Float = 0.34f,
    private val linearDamping: Float = 0.985f,
    private val angularDamping: Float = 0.982f
) {
    data class Vec3(var x: Float, var y: Float, var z: Float) {
        operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
        operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
        operator fun times(scale: Float) = Vec3(x * scale, y * scale, z * scale)
        fun dot(other: Vec3) = x * other.x + y * other.y + z * other.z
        fun length() = sqrt(dot(this))
        fun normalized(): Vec3 {
            val length = length().coerceAtLeast(1e-7f)
            return this * (1f / length)
        }
    }

    data class Quaternion(var x: Float, var y: Float, var z: Float, var w: Float) {
        fun normalized(): Quaternion {
            val n = sqrt(x*x + y*y + z*z + w*w).coerceAtLeast(1e-7f)
            return Quaternion(x/n, y/n, z/n, w/n)
        }
        operator fun times(b: Quaternion) = Quaternion(
            w*b.x + x*b.w + y*b.z - z*b.y,
            w*b.y - x*b.z + y*b.w + z*b.x,
            w*b.z + x*b.y - y*b.x + z*b.w,
            w*b.w - x*b.x - y*b.y - z*b.z
        )
        fun rotate(v: Vec3): Vec3 {
            val qv = Quaternion(v.x, v.y, v.z, 0f)
            val inverse = Quaternion(-x, -y, -z, w)
            val r = this * qv * inverse
            return Vec3(r.x, r.y, r.z)
        }
    }

    // Face values are assigned to local normals. Opposite faces sum to seven.
    // Mapping verified against the six textured face meshes in dice.glb:
    // +Z=1, +Y=5, +X=3, -X=4, -Y=2, -Z=6.
    private val faces = listOf(
        Face(Vec3(0f, 0f, 1f), 1),
        Face(Vec3(0f, 1f, 0f), 5),
        Face(Vec3(1f, 0f, 0f), 3),
        Face(Vec3(-1f, 0f, 0f), 4),
        Face(Vec3(0f, -1f, 0f), 2),
        Face(Vec3(0f, 0f, -1f), 6)
    )
    private data class Face(val normal: Vec3, val value: Int)

    var position = Vec3(0f, 0f, 0f)
        private set
    var orientation = Quaternion(0f, 0f, 0f, 1f)
        private set
    private var velocity = Vec3(0f, 0f, 0f)
    private var angularVelocity = Vec3(0f, 0f, 0f)
    private var planePoint = Vec3(0f, 0f, 0f)
    private var planeNormal = Vec3(0f, 1f, 0f)
    var isActive = false
        private set
    var isSettled = true
        private set
    private var quietTime = 0f

    /**
     * Launch from a camera-near start toward the board plane.
     * All vectors must use the same coordinate frame and meters.
     */
    fun launch(
        start: Vec3,
        initialVelocity: Vec3,
        initialAngularVelocity: Vec3,
        targetPlanePoint: Vec3,
        targetPlaneNormal: Vec3,
        initialOrientation: Quaternion = randomOrientation()
    ) {
        position = start
        velocity = initialVelocity
        angularVelocity = initialAngularVelocity
        orientation = initialOrientation.normalized()
        planePoint = targetPlanePoint
        planeNormal = targetPlaneNormal.normalized()
        isActive = true
        isSettled = false
        quietTime = 0f
    }

    /** Advance simulation; cap dt to keep collisions stable after frame stalls. */
    fun step(deltaSeconds: Float) {
        if (!isActive || isSettled) return
        var remaining = deltaSeconds.coerceIn(0f, 1f / 20f)
        while (remaining > 0f) {
            val dt = minOf(remaining, 1f / 120f)
            integrate(dt)
            remaining -= dt
        }
    }

    private fun integrate(dt: Float) {
        val normal = planeNormal
        velocity += planeNormal * (-gravity * dt)
        position += velocity * dt

        // Conservative sphere support radius for a cube: stable plane contact
        // without testing against the board's individual triangles.
        val support = halfExtent * (
            abs(normal.dot(orientation.rotate(Vec3(1f, 0f, 0f)))) +
            abs(normal.dot(orientation.rotate(Vec3(0f, 1f, 0f)))) +
            abs(normal.dot(orientation.rotate(Vec3(0f, 0f, 1f))))
        )
        val signedDistance = (position - planePoint).dot(normal) - support
        if (signedDistance < 0f) {
            position += normal * (-signedDistance)
            val normalSpeed = velocity.dot(normal)
            if (normalSpeed < 0f) {
                velocity -= normal * ((1f + restitution) * normalSpeed)
                // Tangential friction is deliberately mild to preserve a natural roll.
                val normalVelocity = normal * velocity.dot(normal)
                val tangentVelocity = velocity + normalVelocity * -1f
                velocity = normalVelocity + tangentVelocity * 0.82f
                angularVelocity = angularVelocity * 0.88f
            }
        }

        val speed = angularVelocity.length()
        if (speed > 1e-5f) {
            val halfAngle = speed * dt * 0.5f
            val scale = kotlin.math.sin(halfAngle) / speed
            val delta = Quaternion(
                angularVelocity.x * scale,
                angularVelocity.y * scale,
                angularVelocity.z * scale,
                kotlin.math.cos(halfAngle)
            )
            orientation = (delta * orientation).normalized()
        }
        velocity = velocity * linearDamping
        angularVelocity = angularVelocity * angularDamping

        if (velocity.length() < 0.035f && angularVelocity.length() < 0.12f &&
            abs((position - planePoint).dot(normal) - support) < 0.0015f
        ) {
            quietTime += dt
            if (quietTime >= 0.28f) {
                velocity = Vec3(0f, 0f, 0f)
                angularVelocity = Vec3(0f, 0f, 0f)
                // The simplified contact model has no full rigid-body torque solver.
                // Once motion is negligible, align the nearest numbered face with
                // the board normal so the die visibly finishes face-up.
                alignNearestFaceToPlane()
                isSettled = true
                isActive = false
            }
        } else {
            quietTime = 0f
        }
    }

    /**
     * Correct the final resting pose so the selected face is exactly parallel
     * to the board. This compensates for the intentionally lightweight contact
     * model, which does not integrate a full contact torque/friction solver.
     */
    private fun alignNearestFaceToPlane() {
        val face = faces.maxBy { orientation.rotate(it.normal).dot(planeNormal) }
        val from = orientation.rotate(face.normal).normalized()
        val to = planeNormal
        val dot = from.dot(to).coerceIn(-1f, 1f)
        val correction = if (dot < -0.9999f) {
            val axis = if (abs(from.x) < 0.8f) {
                Vec3(0f, -from.z, from.y)
            } else {
                Vec3(-from.y, from.x, 0f)
            }.normalized()
            Quaternion(axis.x, axis.y, axis.z, 0f)
        } else {
            val cross = Vec3(
                from.y * to.z - from.z * to.y,
                from.z * to.x - from.x * to.z,
                from.x * to.y - from.y * to.x
            )
            Quaternion(cross.x, cross.y, cross.z, 1f + dot).normalized()
        }
        orientation = (correction * orientation).normalized()
    }

    /** Face most aligned with the board's outward normal. */
    fun topFaceValue(): Int {
        val up = planeNormal
        return faces.maxBy { orientation.rotate(it.normal).dot(up) }.value
    }

    fun reset() {
        velocity = Vec3(0f, 0f, 0f)
        angularVelocity = Vec3(0f, 0f, 0f)
        isActive = false
        isSettled = true
        quietTime = 0f
    }

    private fun randomOrientation(): Quaternion {
        val u1 = kotlin.random.Random.nextFloat()
        val u2 = kotlin.random.Random.nextFloat()
        val u3 = kotlin.random.Random.nextFloat()
        val a = sqrt(1f - u1)
        val b = sqrt(u1)
        return Quaternion(
            a * kotlin.math.sin(2f * Math.PI.toFloat() * u2),
            a * kotlin.math.cos(2f * Math.PI.toFloat() * u2),
            b * kotlin.math.sin(2f * Math.PI.toFloat() * u3),
            b * kotlin.math.cos(2f * Math.PI.toFloat() * u3)
        )
    }
}
