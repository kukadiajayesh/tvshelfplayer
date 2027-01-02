package com.tv.shelf.player

import com.tv.shelf.player.account.Fields
import com.tv.shelf.player.account.PasswordLock
import com.tv.shelf.player.account.decodeEntries
import com.tv.shelf.player.account.encodeEntries
import com.tv.shelf.player.account.localVideo
import com.tv.shelf.player.account.markOf
import com.tv.shelf.player.account.merge
import com.tv.shelf.player.account.pcOf
import com.tv.shelf.player.account.pickProgress
import com.tv.shelf.player.account.pickTorrent
import com.tv.shelf.player.account.progressId
import com.tv.shelf.player.account.progressOf
import com.tv.shelf.player.account.sharedIds
import com.tv.shelf.player.account.sharedPassword
import com.tv.shelf.player.account.sharedVideo
import com.tv.shelf.player.account.toFields
import com.tv.shelf.player.account.torrentOf
import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.torrent.SavedTorrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {
  private val hash = "08ada5a7a6183aae1e09d831df6748d566095a10"
  private val a: Fields = mapOf("value" to "a")
  private val b: Fields = mapOf("value" to "b")
  private val c: Fields = mapOf("value" to "c")
  private fun merged(here: Map<String, Fields>, base: Map<String, Fields>, there: Map<String, Fields>) = merge(here, base, there) { _, theirs -> theirs }

  @Test fun keepsEverythingAtTheFirstSignIn() {
    val result = merged(here = mapOf("1" to a, "both" to b), base = emptyMap(), there = mapOf("2" to a, "both" to c))
    assertEquals(mapOf("1" to a, "2" to a, "both" to c), result.all)
    assertEquals(mapOf("2" to a, "both" to c), result.toStore)
    assertEquals(mapOf("1" to a), result.toSend)
  }

  @Test fun tellsAddedFromRemoved() {
    val base = mapOf("1" to a, "2" to a, "3" to a)
    // 1 was removed here and 2 there. 4 was added here and 5 there.
    val result = merged(here = mapOf("2" to a, "3" to a, "4" to a), base, there = mapOf("1" to a, "3" to a, "5" to a))
    assertEquals(setOf("3", "4", "5"), result.all.keys)
    assertEquals(mapOf("2" to null, "5" to a), result.toStore)
    assertEquals(mapOf("1" to null, "4" to a), result.toSend)
  }

  @Test fun takesTheOneThatHasChanged() {
    val base = mapOf("x" to a)
    assertEquals(b, merged(mapOf("x" to b), base, mapOf("x" to a)).all["x"])
    assertEquals(b, merged(mapOf("x" to a), base, mapOf("x" to b)).all["x"])
    assertEquals(c, merged(mapOf("x" to b), base, mapOf("x" to c)).all["x"])
    // Changed by one and removed by the other: it stays.
    assertEquals(b, merged(mapOf("x" to b), base, emptyMap()).all["x"])
    assertEquals(b, merged(emptyMap(), base, mapOf("x" to b)).all["x"])
    assertTrue(merged(emptyMap(), base, emptyMap()).all.isEmpty())
  }

  @Test fun hasNothingToDoTheSecondTime() {
    val first = merged(mapOf("1" to a, "2" to b), mapOf("2" to a, "3" to a), mapOf("2" to a, "3" to a, "4" to c))
    val second = merged(first.all, first.all, first.all)
    assertTrue(second.toStore.isEmpty() && second.toSend.isEmpty())
    // Also when the app ended before it could remember that both agree.
    val again = merged(first.all, mapOf("2" to a, "3" to a), first.all)
    assertEquals(first.all, again.all)
    assertTrue(again.toStore.isEmpty() && again.toSend.isEmpty())
  }

  @Test fun leavesAloneWhatItCannotRead() {
    val both = mapOf("odd" to a, "x" to a)
    val result = merge(both, both, mapOf("x" to b), unreadable = setOf("odd")) { _, theirs -> theirs }
    assertEquals(mapOf("x" to b), result.toStore)
    assertTrue(result.toSend.isEmpty())
    // And once it can be read again, it is not taken for something new.
    assertEquals(mapOf("odd" to a, "x" to b), result.all)
  }

  @Test fun remembersWhatBothHad() {
    val entries: Map<String, Fields> = mapOf("x" to mapOf("text" to "“a” \\ b", "small" to 5L, "large" to 1_800_000_000_000L, "yes" to true), "empty" to emptyMap())
    assertEquals(entries, decodeEntries(encodeEntries(entries)))
    assertTrue(decodeEntries("").isEmpty())
    assertTrue(decodeEntries("{broken").isEmpty())
  }

  @Test fun sendsTorrents() {
    val link = SavedTorrent(hash, "Sintel", "magnet:?xt=urn:btih:$hash", null, 7)
    val file = SavedTorrent("b", "From a file", null, hash, 5)
    listOf(link, file).forEach { assertEquals(it, torrentOf(it.id, it.toFields())) }
    assertFalse("hash" in link.toFields())
    // The id is the name of a file on the device.
    assertNull(torrentOf("../../shared_prefs/connection", file.toFields()))
    assertNull(torrentOf("b", link.toFields() + ("link" to "file:///sdcard/a")))
    assertNull(torrentOf("b", link.toFields() + ("link" to 5L)))
    assertNull(torrentOf("b", file.toFields() - "name"))
  }

  @Test fun keepsWhatIsKnownAboutATorrent() {
    val opened = SavedTorrent(hash, "Sintel (2010)", "magnet:?xt=urn:btih:$hash", hash, 5)
    val addedAgain = SavedTorrent(hash, "Torrent 08ada5", "magnet:?xt=urn:btih:$hash", null, 9)
    val both = opened.copy(addedAt = 9)
    assertEquals(both, torrentOf(hash, pickTorrent(opened.toFields(), addedAgain.toFields())))
    assertEquals(both, torrentOf(hash, pickTorrent(addedAgain.toFields(), opened.toFields())))
  }

  @Test fun neverSendsAPassword() {
    val pc = PcConfig("192.168.1.20", "me@example.org", "secret", "D,Media", "Study", "pc2")
    assertFalse(pc.toFields().toString().contains("secret"))
    assertEquals(pc.copy(password = "", id = ""), pcOf(pc.toFields()))
    assertNull(pcOf(pc.toFields() + ("host" to " ")))
    assertNull(pcOf(emptyMap()))
    val chosen = pc.copy(folders = "D\\Movies|H")
    assertEquals(chosen.copy(password = "", id = ""), pcOf(chosen.toFields()))
  }

  @Test fun locksThePasswordForTheAccount() {
    val pc = PcConfig("192.168.1.20", "Me", "pä55 wörd", id = "pc2")
    val lock = PasswordLock("109876543210987654321", "firebase-user")
    val text = lock.close(pc)
    assertFalse(text.contains("pä55"))
    // On another device of the same viewer, where the PC has another number.
    val there = PasswordLock("109876543210987654321", "firebase-user")
    assertEquals("pä55 wörd", there.open(PcConfig("192.168.1.20", "me"), text))
    assertEquals(text, there.close(pc.copy(id = "", name = "Study", shares = "D")))
    assertNotEquals(text, lock.close(pc.copy(password = "pä55 wörd!")))
    // For nobody else, no other PC, and not if somebody has changed it.
    assertNull(PasswordLock("109876543210987654322", "firebase-user").open(pc, text))
    assertNull(PasswordLock("109876543210987654321", "other-user").open(pc, text))
    assertNull(lock.open(pc.copy(host = "192.168.1.66"), text))
    assertNull(lock.open(pc, (if (text[20] == 'A') "B" else "A").let { text.replaceRange(20, 21, it) }))
    listOf("", "abc", "!!!", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").forEach { assertNull(lock.open(pc, it)) }
  }

  @Test fun neitherLosesNorLeaksAPassword() {
    val lock = PasswordLock("1", "a")
    val pc = PcConfig("192.168.1.20", "me", "secret")
    val lost = pc.copy(password = "")
    val saved = pc.toFields() + ("password" to lock.close(pc))
    fun shared(pc: PcConfig, there: Map<String, Any>?, lock: PasswordLock? = PasswordLock("1", "a"), isHeldBack: Boolean = false) = sharedPassword(pc, there, lock, isHeldBack)
    assertEquals(saved["password"], shared(pc, null))
    assertEquals(saved["password"], shared(pc, saved))
    // A new one replaces it.
    assertNotEquals(saved["password"], shared(pc.copy(password = "new"), saved))
    // This device still has to take it over, and then it differs from what is there.
    assertNull(shared(lost, saved))
    // What it cannot read stays as it is.
    assertEquals(saved["password"], shared(lost, saved, PasswordLock("2", "b")))
    assertEquals(saved["password"], shared(pc, saved, lock = null))
    // It belongs to the address and the user.
    assertNull(shared(lost.copy(host = "192.168.1.66"), saved, PasswordLock("2", "b")))
    // Typed for another viewer. What the account has stays.
    assertNull(shared(pc, pc.toFields(), isHeldBack = true))
    assertEquals(saved["password"], shared(pc.copy(password = "another"), saved, isHeldBack = true))
    // Known again after a change of anything but the password.
    val mark = markOf(pc, "salt")
    assertEquals(mark, markOf(pc.copy(host = "192.168.1.20", username = "ME", shares = "D", folders = "D\\Movies"), "salt"))
    listOf(markOf(pc.copy(password = "Secret"), "salt"), markOf(pc.copy(host = "192.168.1.66"), "salt"), markOf(pc, "other")).forEach { assertNotEquals(mark, it) }
  }

  @Test fun takesOverAPasswordFromTheAccount() {
    val pc = PcConfig("192.168.1.20", "me", "old", id = "pc2")
    assertEquals("new", pc.changedTo(PcConfig("192.168.1.20", "me", "new")).password)
    assertEquals("new", pc.changedTo(PcConfig("192.168.1.66", "me", "new")).password)
    assertEquals("old", pc.changedTo(PcConfig("192.168.1.20", "me")).password)
  }

  @Test fun asksForThePasswordOfAnotherAccount() {
    val pc = PcConfig("192.168.1.20", "me", "secret", id = "pc2")
    assertEquals(pc.copy(name = "Study", shares = "D"), pc.changedTo(PcConfig("192.168.1.20", "ME", "", "D", "Study")).copy(username = "me"))
    assertEquals("", pc.changedTo(PcConfig("192.168.1.66", "me")).password)
    assertEquals("", pc.changedTo(PcConfig("192.168.1.20", "you")).password)
    assertEquals("pc2", pc.changedTo(PcConfig("192.168.1.66", "me")).id)
  }

  @Test fun knowsThePcsOfOtherDevices() {
    val study = PcConfig("192.168.1.20", "me")
    val attic = PcConfig("192.168.1.30", "me", id = "pc2")
    val ids = sharedIds(listOf(study, attic), emptyMap(), emptyMap())
    // The other device has them the other way round.
    val other = sharedIds(listOf(attic.copy(id = ""), study.copy(id = "pc2", host = "192.168.1.20")), emptyMap(), emptyMap())
    assertEquals(ids[""], other["pc2"])
    assertEquals(ids["pc2"], other[""])
    // After a change of address it is still the same one, also for a device that only knows the new address.
    val moved = study.copy(host = "192.168.1.99")
    assertEquals(ids, sharedIds(listOf(moved, attic), ids, emptyMap()))
    assertEquals(ids.getValue(""), sharedIds(listOf(moved), emptyMap(), mapOf(ids.getValue("") to moved))[""])
    // Another PC that gets the old address must not be taken for it.
    val late = sharedIds(listOf(moved, study.copy(id = "pc3")), ids - "pc2", mapOf(ids.getValue("") to moved))
    assertNotEquals(late[""], late["pc3"])
    assertEquals(setOf("pc2"), sharedIds(listOf(attic), ids, emptyMap()).keys)
  }

  @Test fun findsTheSameVideoOnEveryDevice() {
    val here = mapOf("" to "pc-a", "pc2" to "pc-b")
    val there = mapOf("" to "pc-b", "pc5" to "pc-a")
    fun onTheOther(id: String) = sharedVideo(id, here)?.let { localVideo(it, there) }
    assertEquals("pc5:H\\Downloads\\a.mkv", onTheOther("H\\Downloads\\a.mkv"))
    assertEquals("D$\\b: c.mkv", onTheOther("pc2:D$\\b: c.mkv"))
    // Those are the same everywhere.
    listOf("gdrive:\\1x\\film.mkv", "torrent:files\\$hash\\0\\a.mkv").forEach { assertEquals(it, onTheOther(it)) }
    assertNull(sharedVideo("pc9:H\\a.mkv", here))
    assertNull(localVideo("pc-c:H\\a.mkv", there))
  }

  @Test fun sendsProgress() {
    val old = Progress(10_000, 90_000, 5)
    val new = Progress(20_000, 90_000, 6)
    assertEquals(old, progressOf(old.toFields("pc-a:H\\a.mkv")))
    assertNull(progressOf(old.toFields("x") - "position"))
    assertNull(progressOf(old.toFields("x") + ("updatedAt" to "5")))
    assertEquals(new, progressOf(pickProgress(old.toFields("x"), new.toFields("x"), now = 10)))
    assertEquals(new, progressOf(pickProgress(new.toFields("x"), old.toFields("x"), now = 10)))
    // From a device whose clock is years ahead.
    val wrong = Progress(30_000, 90_000, 9_000_000_000_000)
    assertEquals(new, progressOf(pickProgress(new.toFields("x"), wrong.toFields("x"), now = 10)))
    assertEquals(new, progressOf(pickProgress(wrong.toFields("x"), new.toFields("x"), now = 10)))
    assertTrue(progressId("pc-a:H\\Some/very long name.mkv").matches(Regex("[0-9a-f]{40}")))
  }
}
