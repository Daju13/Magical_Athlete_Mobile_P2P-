package com.magicalathlete.p2p.ar

/**
 * Finds a stable foot-contact pivot from runner vertices already transformed
 * into the renderer's board-local coordinate system.
 *
 * The lowest vertex plane is the actual contact plane. A small tolerance groups
 * vertices that belong to the same sole instead of trusting the GLB node origin.
 */
internal object RunnerFootPivot {
    private const val DEFAULT_CONTACT_TOLERANCE_METERS = 0.0001f

    fun fromPositions(
        positions: FloatArray,
        contactToleranceMeters: Float = DEFAULT_CONTACT_TOLERANCE_METERS
    ): FloatArray {
        require(positions.isNotEmpty() && positions.size % 3 == 0) {
            "Runner positions must contain one or more XYZ vertices"
        }
        require(contactToleranceMeters >= 0f && contactToleranceMeters.isFinite()) {
            "Contact tolerance must be a finite non-negative distance"
        }

        var minY = Float.POSITIVE_INFINITY
        for (i in positions.indices step 3) {
            val y = positions[i + 1]
            require(y.isFinite()) { "Runner vertex contains a non-finite Y coordinate" }
            minY = minOf(minY, y)
        }

        var sumX = 0.0
        var sumZ = 0.0
        var contactCount = 0
        val contactLimit = minY + contactToleranceMeters
        for (i in positions.indices step 3) {
            if (positions[i + 1] <= contactLimit) {
                require(positions[i].isFinite() && positions[i + 2].isFinite()) {
                    "Runner contact vertex contains a non-finite coordinate"
                }
                sumX += positions[i]
                sumZ += positions[i + 2]
                contactCount++
            }
        }
        check(contactCount > 0) { "Runner has no vertices on its foot-contact plane" }

        return floatArrayOf(
            (sumX / contactCount).toFloat(),
            minY,
            (sumZ / contactCount).toFloat()
        )
    }
}
