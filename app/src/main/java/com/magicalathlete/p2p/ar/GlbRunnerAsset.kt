package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal GLB 2.0 reader for the single-mesh Alchemist test runner. */
internal data class GlbRunnerAsset(
    val positions: FloatArray,
    val uvs: FloatArray,
    val indices: ShortArray,
    val textureBytes: ByteArray,
    val nodeScale: FloatArray,
    val nodeTranslation: FloatArray,
    val alphaBlend: Boolean,
    /** Mesh-node origin after the same authored transform and axis conversion as its vertices. */
    val pivotPosition: FloatArray
) {
    companion object {
        fun load(context: Context, path: String): GlbRunnerAsset {
            val bytes = context.assets.open(path).use { it.readBytes() }
            require(bytes.size >= 20) { "Runner GLB header is truncated" }
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(input.int == 0x46546C67 && input.int == 2) { "Invalid runner GLB 2.0 header" }
            val declaredLength = input.int
            require(declaredLength in 20..bytes.size) { "Invalid runner GLB length" }

            var json: JSONObject? = null
            var binary: ByteArray? = null
            while (input.position() + 8 <= declaredLength) {
                val length = input.int
                val type = input.int
                require(length >= 0 && input.position() + length <= declaredLength) { "Invalid GLB chunk length" }
                val chunk = ByteArray(length)
                input.get(chunk)
                when (type) {
                    0x4E4F534A -> json = JSONObject(String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r'))
                    0x004E4942 -> binary = chunk
                }
            }
            val doc = requireNotNull(json) { "Runner GLB JSON chunk missing" }
            val bin = requireNotNull(binary) { "Runner GLB BIN chunk missing" }
            val views = doc.getJSONArray("bufferViews")
            val accessors = doc.getJSONArray("accessors")
            val mesh = doc.getJSONArray("meshes").getJSONObject(0)
            val primitive = mesh.getJSONArray("primitives").getJSONObject(0)
            require(primitive.optInt("mode", 4) == 4) { "Runner mesh must use TRIANGLES" }
            val attrs = primitive.getJSONObject("attributes")
            val positionAccessor = accessors.getJSONObject(attrs.getInt("POSITION"))
            val uvAccessor = accessors.getJSONObject(attrs.getInt("TEXCOORD_0"))
            require(positionAccessor.getString("type") == "VEC3" && positionAccessor.getInt("componentType") == 5126) {
                "Runner POSITION must be FLOAT VEC3"
            }
            require(uvAccessor.getString("type") == "VEC2" && uvAccessor.getInt("componentType") == 5126) {
                "Runner TEXCOORD_0 must be FLOAT VEC2"
            }
            val vertexCount = positionAccessor.getInt("count")
            require(uvAccessor.getInt("count") == vertexCount) { "Runner POSITION/UV count mismatch" }

            fun readFloats(accessor: JSONObject, components: Int): FloatArray {
                val view = views.getJSONObject(accessor.getInt("bufferView"))
                val offset = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
                val stride = view.optInt("byteStride", components * 4)
                require(stride >= components * 4) { "Invalid runner accessor stride" }
                val result = FloatArray(accessor.getInt("count") * components)
                val data = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until accessor.getInt("count")) {
                    val base = offset + i * stride
                    require(base >= 0 && base + components * 4 <= bin.size) { "Runner accessor exceeds BIN chunk" }
                    for (c in 0 until components) result[i * components + c] = data.getFloat(base + c * 4)
                }
                return result
            }

            val positions = readFloats(positionAccessor, 3)
            val uvs = readFloats(uvAccessor, 2)
            val indicesAccessor = accessors.getJSONObject(primitive.getInt("indices"))
            require(indicesAccessor.getString("type") == "SCALAR") { "Runner indices must be SCALAR" }
            val indexView = views.getJSONObject(indicesAccessor.getInt("bufferView"))
            val indexOffset = indexView.optInt("byteOffset", 0) + indicesAccessor.optInt("byteOffset", 0)
            val indexCount = indicesAccessor.getInt("count")
            val componentType = indicesAccessor.getInt("componentType")
            require(componentType == 5123) { "Runner index format must be UNSIGNED_SHORT" }
            val indexData = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            val indices = ShortArray(indexCount) { i ->
                val value = indexData.getShort(indexOffset + i * 2).toInt() and 0xFFFF
                require(value < vertexCount) { "Runner index references missing vertex" }
                value.toShort()
            }
            require(indices.isNotEmpty() && indices.size % 3 == 0) { "Runner indices are not a triangle list" }

            val materialIndex = primitive.optInt("material", -1)
            require(materialIndex >= 0) { "Runner material is missing" }
            val material = doc.getJSONArray("materials").getJSONObject(materialIndex)
            val pbr = material.getJSONObject("pbrMetallicRoughness")
            val textureIndex = pbr.getJSONObject("baseColorTexture").getInt("index")
            val texture = doc.getJSONArray("textures").getJSONObject(textureIndex)
            val image = doc.getJSONArray("images").getJSONObject(texture.getInt("source"))
            val imageView = views.getJSONObject(image.getInt("bufferView"))
            val imageOffset = imageView.optInt("byteOffset", 0)
            val imageLength = imageView.getInt("byteLength")
            require(imageLength > 0 && imageOffset >= 0 && imageOffset + imageLength <= bin.size) {
                "Runner embedded texture is outside BIN chunk"
            }
            val textureBytes = bin.copyOfRange(imageOffset, imageOffset + imageLength)
            val bitmap = BitmapFactory.decodeByteArray(textureBytes, 0, textureBytes.size)
                ?: error("Runner embedded texture cannot be decoded")
            bitmap.recycle()

            val nodes = doc.getJSONArray("nodes")
            val node = (0 until nodes.length()).map { nodes.getJSONObject(it) }
                .firstOrNull { it.optInt("mesh", -1) == 0 }
                ?: error("Runner mesh node not found")
            fun vector(name: String, defaults: FloatArray) =
                if (node.has(name)) FloatArray(3) { node.getJSONArray(name).getDouble(it).toFloat() } else defaults
            val scale = vector("scale", floatArrayOf(1f, 1f, 1f))
            val translation = vector("translation", floatArrayOf(0f, 0f, 0f))
            val alphaBlend = material.optString("alphaMode", "OPAQUE") == "BLEND"

            // Bake the authored scale/translation into the vertices, preserving the GLB dimensions.
            for (i in positions.indices step 3) {
                positions[i] = positions[i] * scale[0] + translation[0]
                positions[i + 1] = positions[i + 1] * scale[1] + translation[1]
                positions[i + 2] = positions[i + 2] * scale[2] + translation[2]

                // The runner's authored forward axis is -Z; the board frame also
                // maps local +Y to the back side (away from the camera). Rotate 180°
                // around local X: Y and Z change sign, X stays unchanged. This is a
                // proper rotation (det = +1), not a reflection. The renderer anchors
                // the transformed maximum-Y (feet) to the visible board surface.
                positions[i + 1] = -positions[i + 1]
                positions[i + 2] = -positions[i + 2]
            }
            // The Blender mesh origin is the runner's foot pivot. Apply the same
            // 180-degree X conversion to that origin so the renderer can place the
            // pivot itself on the board instead of guessing from mesh bounds.
            val pivotPosition = floatArrayOf(translation[0], -translation[1], -translation[2])
            return GlbRunnerAsset(positions, uvs, indices, textureBytes, scale, translation, alphaBlend, pivotPosition)
        }
    }
}
