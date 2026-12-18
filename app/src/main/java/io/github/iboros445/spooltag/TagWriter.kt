package io.github.iboros445.spooltag

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.MifareClassic
import java.io.IOException

private val FF = ByteArray(6) { 0xFF.toByte() }

fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }
private fun blk(d: ByteArray, b: Int) = d.copyOfRange(b * 16, b * 16 + 16)
private fun keyA(d: ByteArray, s: Int) = d.copyOfRange(s * 64 + 48, s * 64 + 54)
private fun keyB(d: ByteArray, s: Int) = d.copyOfRange(s * 64 + 58, s * 64 + 64)

sealed interface Outcome {
    data class NeedRetap(val uid: String) : Outcome
    data class Done(val ams: AmsSafety) : Outcome
    /** [retry]: tapping the same sticker again is expected to continue the job. */
    data class Error(val msg: String, val retry: Boolean) : Outcome
}

/**
 * Bambu AMS units (Lite, 2 Pro, HT...) write junk to block 0 of any tag that passes their signature check.
 * Genuine tags refuse that write; magic stickers that ignore their access bits accept it and go dead.
 */
enum class AmsSafety { SAFE, VULNERABLE, UNKNOWN }

enum class TagKind { BLANK, WRITTEN, PARTIAL, LOCKED, NOT_CLASSIC, READ_ERROR }

class Identified(val uid: String, val kind: TagKind, val ref: DumpRef?, val info: String = "")

private class Io(val mfc: MifareClassic) {
    /** A failed MIFARE auth halts the card, so reconnect before the next attempt. */
    fun auth(s: Int, key: ByteArray, useA: Boolean = true): Boolean {
        val ok = try {
            if (useA) mfc.authenticateSectorWithKeyA(s, key) else mfc.authenticateSectorWithKeyB(s, key)
        } catch (e: TagLostException) {
            throw e
        } catch (e: IOException) {
            false
        }
        if (!ok) {
            runCatching { mfc.close() }
            mfc.connect()
        }
        return ok
    }

    fun authDump(s: Int, d: ByteArray) = auth(s, keyA(d, s), true) || auth(s, keyB(d, s), false)
}

/**
 * Writing a Bambu dump to a CUID (gen2) sticker, in two taps:
 *  1. Write block 0 (UID) only, with the factory key, then read it back. Nothing is locked yet,
 *     so a sticker that refuses the UID change is not wasted.
 *  2. On the next tap the sticker answers with the new UID. Each sector gets its data blocks
 *     first and its trailer (Bambu keys + write-never access bits) last; sectors that already
 *     carry this dump's keys are skipped, so an interrupted write resumes. Then everything is
 *     read back with the dump's keys and compared.
 */
object TagWriter {
    fun write(tag: Tag, dump: ByteArray, progress: (Float) -> Unit): Outcome {
        val mfc = MifareClassic.get(tag)
            ?: return Outcome.Error("הטלפון לא מזהה את המדבקה כ-MIFARE Classic.", false)
        return try {
            mfc.connect()
            when {
                mfc.size != MifareClassic.SIZE_1K ->
                    Outcome.Error("זו לא מדבקת 1K (${mfc.size} בתים).", false)
                tag.id.size != 4 ->
                    Outcome.Error("ל-UID של המדבקה יש ${tag.id.size} בתים; צריך מדבקת S50 עם UID של 4 בתים.", false)
                !tag.id.contentEquals(dump.copyOfRange(0, 4)) -> setUid(Io(mfc), dump)
                else -> writeBody(Io(mfc), dump, progress)
            }
        } catch (e: TagLostException) {
            Outcome.Error("הקשר עם המדבקה נותק. הצמד שוב והצריבה תמשיך מאיפה שעצרה.", true)
        } catch (e: IOException) {
            Outcome.Error("שגיאת תקשורת (${e.message ?: e.javaClass.simpleName}). הצמד שוב כדי להמשיך.", true)
        } finally {
            runCatching { mfc.close() }
        }
    }

    private fun setUid(io: Io, d: ByteArray): Outcome {
        val mfc = io.mfc
        if (!io.auth(0, FF)) return Outcome.Error(
            "סקטור 0 נעול במפתח שאינו ברירת המחדל: המדבקה כבר נצרבה ואי אפשר לשנות לה UID. קח מדבקה חדשה.", false
        )
        val want = blk(d, 0)
        try {
            mfc.writeBlock(0, want)
        } catch (e: TagLostException) {
            throw e
        } catch (e: IOException) {
            return Outcome.Error("המדבקה סירבה לכתיבת בלוק 0 (כנראה לא CUID). שום דבר לא ננעל.", false)
        }
        val back = try {
            mfc.readBlock(0)
        } catch (e: TagLostException) {
            throw e
        } catch (e: IOException) {
            null
        }
        if (back != null && !back.copyOfRange(0, 5).contentEquals(want.copyOfRange(0, 5))) {
            return Outcome.Error(
                "ה-UID לא השתנה (נקרא ${back.copyOfRange(0, 4).hex()}). המדבקה לא תומכת בשינוי UID. שום דבר לא ננעל.",
                false
            )
        }
        return Outcome.NeedRetap(want.copyOfRange(0, 4).hex())
    }

    private fun writeBody(io: Io, d: ByteArray, progress: (Float) -> Unit): Outcome {
        val mfc = io.mfc
        for (s in 0 until 16) {
            val first = s * 4
            if (io.auth(s, FF)) {
                for (b in first until first + 3) if (b != 0) mfc.writeBlock(b, blk(d, b))
                mfc.writeBlock(first + 3, blk(d, first + 3))
            } else if (!io.authDump(s, d)) {
                return Outcome.Error("סקטור $s נעול במפתחות של דאמפ אחר. המדבקה לא שמישה לדאמפ הזה.", false)
            }
            progress((s + 1) / 32f)
        }
        for (s in 0 until 16) {
            if (!io.authDump(s, d)) {
                return Outcome.Error("בדיקה: אין גישה לסקטור $s עם המפתחות של הדאמפ. הצמד שוב.", true)
            }
            for (b in s * 4 until s * 4 + 3) {
                val n = if (b == 0) 5 else 16
                if (!mfc.readBlock(b).copyOfRange(0, n).contentEquals(blk(d, b).copyOfRange(0, n))) {
                    return Outcome.Error("בדיקה: בלוק $b לא תואם לדאמפ.", false)
                }
            }
            progress(0.5f + (s + 1) / 32f)
        }
        val ams = try {
            probe(io, d)
        } catch (e: IOException) {
            AmsSafety.UNKNOWN
        }
        return Outcome.Done(ams)
    }

    /**
     * Repeats the AMS's block-0 write, but with the bytes block 0 already holds, so the sticker is unchanged
     * whether or not the write goes through. Accepted with either sector-0 key = the AMS will kill it.
     */
    private fun probe(io: Io, d: ByteArray): AmsSafety {
        val mfc = io.mfc
        var authed = false
        for (useA in listOf(true, false)) {
            if (!io.auth(0, if (useA) keyA(d, 0) else keyB(d, 0), useA)) continue
            authed = true
            val cur = mfc.readBlock(0)
            if (!cur.copyOfRange(0, 4).contentEquals(d.copyOfRange(0, 4))) return AmsSafety.UNKNOWN
            try {
                mfc.writeBlock(0, cur)
                return AmsSafety.VULNERABLE
            } catch (e: TagLostException) {
                throw e
            } catch (e: IOException) {
                // Refused: the card halts after a NAK, so reconnect before trying the other key.
                runCatching { mfc.close() }
                mfc.connect()
            }
        }
        return if (authed) AmsSafety.SAFE else AmsSafety.UNKNOWN
    }

    /** Stand-alone AMS test for a sticker already written with [dump]. Null = lost contact or wrong sticker. */
    fun amsTest(tag: Tag, dump: ByteArray): AmsSafety? {
        if (!tag.id.contentEquals(dump.copyOfRange(0, 4))) return null
        val mfc = MifareClassic.get(tag) ?: return null
        return try {
            mfc.connect()
            probe(Io(mfc), dump)
        } catch (e: IOException) {
            null
        } finally {
            runCatching { mfc.close() }
        }
    }

    fun identify(tag: Tag, catalog: Catalog): Identified {
        val uid = tag.id.hex()
        val ref = catalog.byUid[uid]
        val mfc = MifareClassic.get(tag) ?: return Identified(
            uid, TagKind.NOT_CLASSIC, ref, tag.techList.joinToString { it.substringAfterLast('.') }
        )
        return try {
            mfc.connect()
            val io = Io(mfc)
            val kind = when {
                io.auth(1, FF) -> if (ref != null) TagKind.PARTIAL else TagKind.BLANK
                ref == null -> TagKind.LOCKED
                else -> {
                    val d = catalog.dump(ref.index)
                    if (io.authDump(1, d) && mfc.readBlock(4).contentEquals(blk(d, 4))) TagKind.WRITTEN
                    else TagKind.LOCKED
                }
            }
            Identified(uid, kind, ref)
        } catch (e: IOException) {
            Identified(uid, TagKind.READ_ERROR, ref, e.message ?: "")
        } finally {
            runCatching { mfc.close() }
        }
    }
}
