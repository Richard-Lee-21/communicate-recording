package com.labours.communicaterecording.idempotency

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class IdempotencyKeyFactoryTest {

    // ---- 稳定性 ----

    @Test
    fun `create with sourceId produces stable key`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val key2 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        assertEquals(key1, key2)
    }

    @Test
    fun `create with metadata produces stable key`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", metadata = mapOf("phone" to "138", "time" to "1000"))
        val key2 = IdempotencyKeyFactory.create("dev1", "call_log", metadata = mapOf("phone" to "138", "time" to "1000"))
        assertEquals(key1, key2)
    }

    // ---- 跨设备/跨来源隔离 ----

    @Test
    fun `different deviceId with same sourceId produces different key`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val key2 = IdempotencyKeyFactory.create("dev2", "call_log", sourceId = "12345")
        assertNotEquals(key1, key2)
    }

    @Test
    fun `different sourceType with same deviceId and sourceId produces different key`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val key2 = IdempotencyKeyFactory.create("dev1", "sms", sourceId = "12345")
        assertNotEquals(key1, key2)
    }

    @Test
    fun `different sourceId with same device and type produces different key`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val key2 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12346")
        assertNotEquals(key1, key2)
    }

    @Test
    fun `different deviceId in metadata path produces different key`() {
        val meta = mapOf("phone" to "138")
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", metadata = meta)
        val key2 = IdempotencyKeyFactory.create("dev2", "call_log", metadata = meta)
        assertNotEquals(key1, key2)
    }

    // ---- metadata 顺序无关 ----

    @Test
    fun `metadata order independent`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", metadata = mapOf("phone" to "138", "time" to "1000"))
        val key2 = IdempotencyKeyFactory.create("dev1", "call_log", metadata = linkedMapOf("time" to "1000", "phone" to "138"))
        assertEquals(key1, key2)
    }

    // ---- sourceId 优先 ----

    @Test
    fun `sourceId path and metadata path produce different keys`() {
        val sourceKey = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val metaKey = IdempotencyKeyFactory.create(
            "dev1", "call_log",
            metadata = mapOf("deviceId" to "dev1", "sourceType" to "call_log", "sourceId" to "12345"),
        )
        assertNotEquals(sourceKey, metaKey)
    }

    @Test
    fun `when sourceId is provided metadata is ignored`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        val key2 = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345", metadata = mapOf("extra" to "data"))
        assertEquals(key1, key2)
    }

    // ---- 空/无效输入拒绝 ----

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank deviceId`() {
        IdempotencyKeyFactory.create("", "call_log", sourceId = "12345")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank sourceType`() {
        IdempotencyKeyFactory.create("dev1", "", sourceId = "12345")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects empty metadata when sourceId is absent`() {
        IdempotencyKeyFactory.create("dev1", "call_log")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank sourceId with empty metadata`() {
        IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "  ")
    }

    // ---- 长度前缀编码防碰撞（含分隔符/控制字符） ----

    @Test
    fun `values containing separator characters do not collide`() {
        // 值中包含 unit separator 和 record separator 控制字符
        val key1 = IdempotencyKeyFactory.create("a\u001Fb", "c", sourceId = "d")
        val key2 = IdempotencyKeyFactory.create("a", "b\u001Fc", sourceId = "d")
        assertNotEquals(key1, key2)
    }

    @Test
    fun `values containing pipe characters do not collide`() {
        val key1 = IdempotencyKeyFactory.create("a|b", "c", sourceId = "d")
        val key2 = IdempotencyKeyFactory.create("a", "b|c", sourceId = "d")
        assertNotEquals(key1, key2)
    }

    @Test
    fun `metadata values containing control characters do not collide`() {
        val key1 = IdempotencyKeyFactory.create("dev1", "t", metadata = mapOf("k" to "v\u001Fw"))
        val key2 = IdempotencyKeyFactory.create("dev1", "t", metadata = mapOf("k" to "v", "\u001Fw" to ""))
        assertNotEquals(key1, key2)
    }

    // ---- key 格式 ----

    @Test
    fun `key is 64-char lowercase hex (SHA-256)`() {
        val key = IdempotencyKeyFactory.create("dev1", "call_log", sourceId = "12345")
        assertEquals(64, key.length)
        assert(key.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
