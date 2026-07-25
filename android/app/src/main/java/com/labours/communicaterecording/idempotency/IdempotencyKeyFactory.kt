package com.labours.communicaterecording.idempotency

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 生成幂等键（idempotency key）。
 *
 * 唯一公共入口 [create]，始终包含 deviceId 与 sourceType。
 * - 若 sourceId 非空，则使用 sourceId 作为标识
 * - 否则要求 metadata 非空，按字典序排序后作为 canonical payload
 *
 * 编码方式：所有字符串组件使用 **长度前缀 + UTF-8 字节** 拼接，
 * 从根本上杜绝任何分隔符/控制字符碰撞。最终 SHA-256 生成 hex。
 */
object IdempotencyKeyFactory {

    /**
     * 生成稳定的幂等键。
     *
     * @param deviceId 设备唯一标识，不可为空白
     * @param sourceType 来源类型标识，不可为空白
     * @param sourceId 来源记录 ID（可选）。若非空，则优先使用
     * @param metadata 当 sourceId 缺失时使用的 canonical 元数据。
     *                 键按字典序排序后拼接，保证顺序无关的确定性。
     * @return 64 字符 hex SHA-256
     */
    fun create(
        deviceId: String,
        sourceType: String,
        sourceId: String? = null,
        metadata: Map<String, String> = emptyMap(),
    ): String {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(sourceType.isNotBlank()) { "sourceType must not be blank" }

        val parts = mutableListOf<ByteArray>()

        // 标记段：区分 sourceId 路径与 metadata 路径
        if (!sourceId.isNullOrBlank()) {
            parts.add("SRC".toByteArray(Charsets.UTF_8))
            parts.add(deviceId.toByteArray(Charsets.UTF_8))
            parts.add(sourceType.toByteArray(Charsets.UTF_8))
            parts.add(sourceId.toByteArray(Charsets.UTF_8))
        } else {
            require(metadata.isNotEmpty()) { "metadata must not be empty when sourceId is absent" }
            parts.add("META".toByteArray(Charsets.UTF_8))
            parts.add(deviceId.toByteArray(Charsets.UTF_8))
            parts.add(sourceType.toByteArray(Charsets.UTF_8))
            // 按字典序排列 key，确保顺序无关
            for ((k, v) in metadata.toSortedMap()) {
                parts.add(k.toByteArray(Charsets.UTF_8))
                parts.add(v.toByteArray(Charsets.UTF_8))
            }
        }

        return sha256Hex(lengthPrefixedPayload(parts))
    }

    /**
     * 将多个字节数组用 length-prefix 方式拼接为单一 payload。
     * 每个 part 前写入 4 字节 big-endian 长度，杜绝任何拼接歧义。
     */
    private fun lengthPrefixedPayload(parts: List<ByteArray>): ByteArray {
        val totalSize = parts.sumOf { 4 + it.size }
        val buffer = ByteBuffer.allocate(totalSize)
        for (part in parts) {
            buffer.putInt(part.size)
            buffer.put(part)
        }
        return buffer.array()
    }

    private fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(input)
        return hash.joinToString("") { "%02x".format(it) }
    }
}
