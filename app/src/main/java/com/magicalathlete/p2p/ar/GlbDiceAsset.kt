package com.magicalathlete.p2p.ar

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One independently textured face/mesh from the authored dice GLB. */
internal data class GlbDiceMesh(
    val positions: FloatArray,
    val uvs: FloatArray,
    val indices: ShortArray,
    val textureBytes: ByteArray
)

/** Minimal GLB 2.0 reader for the six independently textured dice faces. */
internal data class GlbDiceAsset(val meshes: List<GlbDiceMesh>) {
    companion object {
        fun load(context: Context, path: String): GlbDiceAsset {
            val bytes = context.assets.open(path).use { it.readBytes() }
            require(bytes.size >= 20) { "Dice GLB header is truncated" }
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(input.int == 0x46546C67 && input.int == 2) { "Invalid dice GLB 2.0 header" }
            val declaredLength = input.int
            require(declaredLength in 20..bytes.size) { "Invalid dice GLB length" }

            var json: JSONObject? = null
            var binary: ByteArray? = null
            while (input.position() + 8 <= declaredLength) {
                val length = input.int
                val type = input.int
                require(length >= 0 && input.position() + length <= declaredLength) { "Invalid GLB chunk length" }
                val chunk = ByteArray(length)
                input.get(chunk)
                when (type) {
                    0x4E4F534A -> json = JSONObject(
                        String(chunk, Charsets.UTF_8).trimEnd('\u0000', ' ', '\n', '\r')
                    )
                    0x004E4942 -> binary = chunk
                }
            }
            val doc = requireNotNull(json) { "Dice GLB JSON chunk missing" }
            val bin = requireNotNull(binary) { "Dice GLB BIN chunk missing" }
            val views = doc.getJSONArray("bufferViews")
            val accessors = doc.getJSONArray("accessors")
            val meshArray = doc.getJSONArray("meshes")
            val materials = doc.getJSONArray("materials")
            val textures = doc.getJSONArray("textures")
            val images = doc.getJSONArray("images")

            fun readFloats(accessor: JSONObject, components: Int): FloatArray {
                require(accessor.getString("type") == if (components == 3) "VEC3" else "VEC2")
                require(accessor.getInt("componentType") == 5126) {
                    "Dice vertex attributes must use FLOAT"
                }
                val view = views.getJSONObject(accessor.getInt("bufferView"))
                val offset = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
                val stride = view.optInt("byteStride", components * 4)
                require(stride >= components * 4) { "Invalid dice accessor stride" }
                val count = accessor.getInt("count")
                val result = FloatArray(count * components)
                val data = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    val base = offset + i * stride
                    require(base >= 0 && base + components * 4 <= bin.size) {
                        "Dice accessor exceeds BIN chunk"
                    }
                    for (c in 0 until components) {
                        result[i * components + c] = data.getFloat(base + c * 4)
                    }
                }
                return result
            }

            val result = ArrayList<GlbDiceMesh>(meshArray.length())
            for (meshIndex in 0 until meshArray.length()) {
                val mesh = meshArray.getJSONObject(meshIndex)
                val primitives = mesh.getJSONArray("primitives")
                require(primitives.length() == 1) {
                    "Dice mesh $meshIndex must contain exactly one primitive"
                }
                val primitive = primitives.getJSONObject(0)
                require(primitive.optInt("mode", 4) == 4) { "Dice mesh must use TRIANGLES" }
                val attrs = primitive.getJSONObject("attributes")
                val positionAccessor = accessors.getJSONObject(attrs.getInt("POSITION"))
                val uvAccessor = accessors.getJSONObject(attrs.getInt("TEXCOORD_0"))
                val positions = readFloats(positionAccessor, 3)
                val uvs = readFloats(uvAccessor, 2)
                val vertexCount = positionAccessor.getInt("count")
                require(uvAccessor.getInt("count") == vertexCount) {
                    "Dice POSITION/UV count mismatch on mesh $meshIndex"
                }

                val indicesAccessor = accessors.getJSONObject(primitive.getInt("indices"))
                require(indicesAccessor.getString("type") == "SCALAR") {
                    "Dice indices must be SCALAR"
                }
                val indexView = views.getJSONObject(indicesAccessor.getInt("bufferView"))
                val indexOffset = indexView.optInt("byteOffset", 0) +
                    indicesAccessor.optInt("byteOffset", 0)
                val indexCount = indicesAccessor.getInt("count")
                val indexType = indicesAccessor.getInt("componentType")
                val indexData = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
                val indices = ShortArray(indexCount) { i ->
                    val value = when (indexType) {
                        5123 -> indexData.getShort(indexOffset + i * 2).toInt() and 0xFFFF
                        5125 -> indexData.getInt(indexOffset + i * 4)
                        else -> error("Unsupported dice index componentType: $indexType")
                    }
                    require(value in 0 until vertexCount) {
                        "Dice index references missing vertex on mesh $meshIndex"
                    }
                    value.toShort()
                }
                require(indices.isNotEmpty() && indices.size % 3 == 0) {
                    "Dice indices are not a triangle list"
                }

                val materialIndex = primitive.optInt("material", -1)
                require(materialIndex in 0 until materials.length()) {
                    "Dice material missing on mesh $meshIndex"
                }
                val material = materials.getJSONObject(materialIndex)
                val pbr = material.getJSONObject("pbrMetallicRoughness")
                val textureIndex = pbr.getJSONObject("baseColorTexture").getInt("index")
                val texture = textures.getJSONObject(textureIndex)
                val image = images.getJSONObject(texture.getInt("source"))
                val imageView = views.getJSONObject(image.getInt("bufferView"))
                val imageOffset = imageView.optInt("byteOffset", 0)
                val imageLength = imageView.getInt("byteLength")
                require(imageLength > 0 && imageOffset >= 0 && imageOffset + imageLength <= bin.size) {
                    "Dice texture is outside BIN chunk on mesh $meshIndex"
                }
                val textureBytes = bin.copyOfRange(imageOffset, imageOffset + imageLength)
                val bitmap = BitmapFactory.decodeByteArray(textureBytes, 0, textureBytes.size)
                    ?: error("Dice embedded texture cannot be decoded on mesh $meshIndex")
                bitmap.recycle()

                result += GlbDiceMesh(positions, uvs, indices, textureBytes)
            }
            require(result.size == 6) {
                "Expected six independently textured dice faces, found ${result.size}"
            }
            return GlbDiceAsset(result)
        }
    }
}
