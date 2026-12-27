package com.magicalathlete.p2p.ar

/**
 * Maps the logical race position used by the 2D engine to the authored GLB node.
 *
 * The board authoring convention is index-preserving: logical space N is SPACE_NN.
 * This is a visual lookup only; it does not own or calculate game movement.
 */
object BoardSpaceMapping {
    const val FIRST_SPACE = 0
    const val LAST_SPACE = 30

    fun nodeName(logicalSpace: Int): String {
        require(logicalSpace in FIRST_SPACE..LAST_SPACE) {
            "Logical board space must be in $FIRST_SPACE..$LAST_SPACE: $logicalSpace"
        }
        return "SPACE_%02d".format(logicalSpace)
    }

    fun index(logicalSpace: Int): Int {
        require(logicalSpace in FIRST_SPACE..LAST_SPACE) {
            "Logical board space must be in $FIRST_SPACE..$LAST_SPACE: $logicalSpace"
        }
        return logicalSpace
    }

    fun orderedNodeNames(): List<String> =
        (FIRST_SPACE..LAST_SPACE).map(::nodeName)
}
