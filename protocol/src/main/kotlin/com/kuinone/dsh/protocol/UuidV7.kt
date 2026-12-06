package com.kuinone.dsh.protocol

import java.security.SecureRandom

/**
 * Device identifiers the DSH Server accepts.
 *
 * `POST /api/v1/device-pairing/sessions/{id}/claim` validates `body.device.deviceId` and rejects
 * anything that is not a UUIDv7 or a ULID with
 * `422 INVALID_MESSAGE "request validation failed" / body.device.deviceId "must be a UUIDv7 or ULID identifier"`.
 * A `wear-<uuid4>` string therefore fails the claim; this generator produces time-ordered UUIDv7.
 */
object UuidV7 {

    private val random = SecureRandom()

    private val UUID7 = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-7[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$",
    )
    private val ULID = Regex("^[0-9A-HJKMNP-TV-Z]{26}$")

    /** True when [value] is an identifier the Server accepts for a device. */
    fun isServerDeviceId(value: String): Boolean = UUID7.matches(value) || ULID.matches(value)

    /** Time-ordered UUIDv7 (RFC 9562): 48-bit millisecond timestamp, version 7, variant `10`. */
    fun newDeviceId(): String = newUuid()

    /** Same shape, for message/envelope ids (`{v,id,type,timestamp,payload}` frames). */
    fun newUuid(): String {
        val bytes = ByteArray(16).also { random.nextBytes(it) }
        val millis = System.currentTimeMillis()
        for (i in 0 until 6) {
            bytes[i] = ((millis shr (8 * (5 - i))) and 0xFF).toByte()
        }
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = StringBuilder(36)
        for (i in bytes.indices) {
            if (i == 4 || i == 6 || i == 8 || i == 10) hex.append('-')
            hex.append("%02x".format(bytes[i].toInt() and 0xFF))
        }
        return hex.toString()
    }
}
