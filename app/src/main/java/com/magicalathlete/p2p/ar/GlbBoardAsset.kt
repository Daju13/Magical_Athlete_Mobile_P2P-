package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, defensive GLB 2.0 reader for the board asset shipped with this app.
 * Supports one triangle primitive with POSITION, TEXCOORD_0, optional indices,
 * and an embedded PNG/JPEG image. It deliberately does not normalize or rewrite
 * mesh coordinates: authored vertex positions are returned unchanged.
 */
internal data class GlbBoardAsset(
    val positions: FloatArray,
    val uvs: FloatArray,
    val indices: ShortArray,
    val textureBytes: ByteArray,
    val minBounds: FloatArray,
    val maxBounds: FloatArray,
    /** Y coordinate of the board face whose vertex normals point toward local +Y. */
    val topSurfaceY: Float
) {
    companion object {
        fun load(context: Context, assetPath: String): GlbBoardAsset {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            require(bytes.size >= 20) { "GLB header is truncated" }
            val source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(source.int == 0x46546C67) { "Invalid GLB magic" }
            require(source.int == 2) { "Only GLB version 2 is supported" }
            val declaredLength = source.int
            require(declaredLength <= bytes.size && declaredLength >= 20) { "Invalid GLB length" }

            var json: JSONObject? = null
            var binary: ByteArray? = null
            while (source.position() + 8 <= declaredLength) {
                val length = source.int
                val type = source.int
                require(length >= 0 && source.position() + length <= declaredLength) {
                    "Invalid GLB chunk length"
                }
                val chunk = ByteArray(length)
                source.get(chunk)
                when (type) {
                    0x4E4F534A -> json = JSONObject(String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r'))
                    0x004E4942 -> binary = chunk
                }
            }
            val doc = requireNotNull(json) { "GLB JSON chunk is missing" }
            val bin = requireNotNull(binary) { "GLB BIN chunk is missing" }
            val bufferViews = doc.getJSONArray("bufferViews")
            val accessors = doc.getJSONArray("accessors")
            val mesh = doc.getJSONArray("meshes").getJSONObject(0)
            val primitive = mesh.getJSONArray("primitives").getJSONObject(0)
            val attributes = primitive.getJSONObject("attributes")
            val positionAccessorIndex = attributes.getInt("POSITION")
            val uvAccessorIndex = attributes.getInt("TEXCOORD_0")
            val positionAccessor = accessors.getJSONObject(positionAccessorIndex)
            val uvAccessor = accessors.getJSONObject(uvAccessorIndex)
            require(positionAccessor.getString("type") == "VEC3" && positionAccessor.getInt("componentType") == 5126) {
                "Board POSITION must be FLOAT VEC3"
            }
            require(uvAccessor.getString("type") == "VEC2" && uvAccessor.getInt("componentType") == 5126) {
                "Board TEXCOORD_0 must be FLOAT VEC2"
            }
            val vertexCount = positionAccessor.getInt("count")
            require(uvAccessor.getInt("count") == vertexCount) { "POSITION/UV count mismatch" }

            fun accessorFloats(accessor: JSONObject, components: Int): FloatArray {
                val view = bufferViews.getJSONObject(accessor.getInt("bufferView"))
                val viewOffset = view.optInt("byteOffset", 0)
                val accessorOffset = accessor.optInt("byteOffset", 0)
                val stride = view.optInt("byteStride", components * 4)
                require(stride >= components * 4) { "Invalid accessor stride" }
                val result = FloatArray(accessor.getInt("count") * components)
                val data = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until accessor.getInt("count")) {
                    val base = viewOffset + accessorOffset + i * stride
                    require(base >= 0 && base + components * 4 <= bin.size) { "Accessor exceeds BIN chunk" }
                    for (c in 0 until components) result[i * components + c] = data.getFloat(base + c * 4)
                }
                return result
            }

            val positions = accessorFloats(positionAccessor, 3)
            val normalAccessor = accessors.getJSONObject(attributes.getInt("NORMAL"))
            require(normalAccessor.getString("type") == "VEC3" && normalAccessor.getInt("componentType") == 5126) {
                "Board NORMAL must be FLOAT VEC3"
            }
            require(normalAccessor.getInt("count") == vertexCount) { "POSITION/NORMAL count mismatch" }
            val normals = accessorFloats(normalAccessor, 3)
            val topFaceY = (0 until vertexCount)
                .filter { normals[it * 3 + 1] > 0.9f }
                .map { positions[it * 3 + 1] }
            require(topFaceY.isNotEmpty()) { "Board has no upward-facing top surface (+Y normal)" }
            val topSurfaceY = topFaceY.average().toFloat()
            // The board's authored texture is mirrored horizontally in the
            // current OpenGL camera/marker convention. Correct the sampling
            // coordinates only: keep mesh vertices, marker pose and scale intact.
            val uvs = accessorFloats(uvAccessor, 2).apply {
                for (i in indices step 2) this[i] = 1f - this[i]
            }
            val indexAccessorIndex = primitive.optInt("indices", -1)
            val indices = if (indexAccessorIndex >= 0) {
                val accessor = accessors.getJSONObject(indexAccessorIndex)
                require(accessor.getString("type") == "SCALAR") { "Indices must be SCALAR" }
                val view = bufferViews.getJSONObject(accessor.getInt("bufferView"))
                val offset = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
                val count = accessor.getInt("count")
                val componentType = accessor.getInt("componentType")
                require(componentType == 5123 || componentType == 5125) { "Only unsigned short/int indices are supported" }
                val result = ShortArray(count)
                val data = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    val value = if (componentType == 5123) data.getShort(offset + i * 2).toInt() and 0xFFFF
                    else data.getInt(offset + i * 4)
                    require(value in 0..65535) { "Index exceeds GLES2 unsigned-short range" }
                    result[i] = value.toShort()
                }
                result
            } else ShortArray(vertexCount) { it.toShort() }
            require(indices.size % 3 == 0) { "Board primitive is not a triangle list" }

            val materialIndex = primitive.optInt("material", 0)
            val material = doc.getJSONArray("materials").getJSONObject(materialIndex)
            val textureIndex = material.getJSONObject("pbrMetallicRoughness")
                .getJSONObject("baseColorTexture").getInt("index")
            val imageIndex = doc.getJSONArray("textures").getJSONObject(textureIndex).getInt("source")
            val image = doc.getJSONArray("images").getJSONObject(imageIndex)
            val imageView = bufferViews.getJSONObject(image.getInt("bufferView"))
            val imageOffset = imageView.optInt("byteOffset", 0)
            val imageLength = imageView.getInt("byteLength")
            require(imageOffset >= 0 && imageLength > 0 && imageOffset + imageLength <= bin.size) {
                "Embedded board texture is outside BIN chunk"
            }
            val textureBytes = bin.copyOfRange(imageOffset, imageOffset + imageLength)
            require(BitmapFactory.decodeByteArray(textureBytes, 0, textureBytes.size) != null) {
                "Embedded board texture cannot be decoded"
            }
            val min = positionAccessor.getJSONArray("min")
            val max = positionAccessor.getJSONArray("max")
            return GlbBoardAsset(
                positions, uvs, indices, textureBytes,
                FloatArray(3) { min.getDouble(it).toFloat() },
                FloatArray(3) { max.getDouble(it).toFloat() },
                topSurfaceY
            )
        }
    }
}
