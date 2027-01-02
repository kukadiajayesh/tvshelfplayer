package com.tv.shelf.player.account

import com.tv.shelf.player.data.PcConfig
import com.tv.shelf.player.data.PcShare
import com.tv.shelf.player.data.Progress
import com.tv.shelf.player.gdrive.DriveTree
import com.tv.shelf.player.torrent.SavedTorrent
import com.tv.shelf.player.torrent.TORRENT_SHARE
import com.tv.shelf.player.torrent.TorrentSource
import java.security.MessageDigest

// How the things the app remembers look in the database, and back. What cannot be read there becomes null.

internal fun SavedTorrent.toFields(): Fields = buildMap {
  put("name", name)
  put("addedAt", addedAt)
  link?.let { put("link", it) }
  hash?.let { put("hash", it) }
}

internal fun torrentOf(id: String, fields: Fields): SavedTorrent? {
  val link = fields["link"] as? String
  // The id becomes the name of a file, and the link is opened as it is.
  if (!id.matches(torrentId) || (link == null) != ("link" !in fields) || (link != null && TorrentSource.ofLink(link) == null)) return null
  return SavedTorrent(id, fields["name"] as? String ?: return null, link, fields["hash"] as? String, fields["addedAt"] as? Long ?: return null)
}

/** When two devices have changed the same torrent: added last, and with the name that somebody has found out. */
internal fun pickTorrent(here: Fields, there: Fields): Fields {
  val newest = if ((here["addedAt"] as Long) > (there["addedAt"] as Long)) here else there
  val other = if (newest === here) there else here
  return if ("hash" in newest || "hash" !in other) newest else newest + other.filterKeys { it == "hash" || it == "name" }
}

/** Without the password, which only goes along encrypted, see [PasswordLock]. */
internal fun PcConfig.toFields(): Fields = mapOf("host" to host, "username" to username, "shares" to shares, "name" to name, FOLDERS to folders)

internal fun pcOf(fields: Fields): PcConfig? {
  fun text(name: String) = fields[name] as? String
  return PcConfig(text("host")?.ifBlank { null } ?: return null, text("username") ?: return null, "", text("shares") ?: return null, text("name") ?: return null, folders = text(FOLDERS).orEmpty())
}

/**
 * What each PC of this device is called in the account, by its id here. Here they are numbered, and every device counts for itself.
 * [known] is what they were called so far. Another one may be [there] already, added by another device.
 * Otherwise the name comes from its address and user, so that two devices that are offline find the same one.
 */
internal fun sharedIds(pcs: List<PcConfig>, known: Map<String, String>, there: Map<String, PcConfig>): Map<String, String> {
  val ids = known.filterKeys { id -> pcs.any { it.id == id } }.toMutableMap()
  pcs.filter { it.id !in ids }.forEach { pc ->
    val own = "pc-" + sha1("${pc.host}|${pc.username}".lowercase()).take(16)
    ids[pc.id] = there.entries.firstOrNull { (id, other) -> id !in ids.values && pc.isSameAccount(other) }?.key
      // The name may belong to a PC that had this address once.
      ?: generateSequence(1) { it + 1 }.map { if (it == 1) own else "$own-$it" }.first { it !in ids.values && it !in there }
  }
  return ids
}

/** What a video is called on all devices, or null if its PC has been removed here. [sharedIds] are those of the PCs. */
internal fun sharedVideo(id: String, sharedIds: Map<String, String>): String? {
  val share = id.substringBefore('\\')
  if (share == DriveTree.SHARE || share == TORRENT_SHARE) return id
  val pc = sharedIds[PcShare.pcId(share)] ?: return null
  return "$pc:${PcShare.name(share)}${id.removePrefix(share)}"
}

/** The other way round. Null if this device does not have the PC. */
internal fun localVideo(video: String, sharedIds: Map<String, String>): String? {
  val share = video.substringBefore('\\')
  if (share == DriveTree.SHARE || share == TORRENT_SHARE) return video
  val pc = sharedIds.entries.firstOrNull { it.value == PcShare.pcId(share) }?.key ?: return null
  return PcShare.of(pc, PcShare.name(share)) + video.removePrefix(share)
}

/** The name of a video can be longer than what the database takes for an id, and have slashes. */
internal fun progressId(video: String) = sha1(video)

internal fun Progress.toFields(video: String): Fields =
  mapOf("video" to video, "position" to positionMs, "duration" to durationMs, "updatedAt" to updatedAt)

internal fun progressOf(fields: Fields): Progress? {
  if (fields["video"] !is String) return null
  return Progress(fields["position"] as? Long ?: return null, fields["duration"] as? Long ?: return null, fields["updatedAt"] as? Long ?: return null)
}

/** The newest. A time well after [now] comes from a device with a wrong clock, and would otherwise win for good. */
internal fun pickProgress(here: Fields, there: Fields, now: Long): Fields {
  fun at(fields: Fields) = (fields["updatedAt"] as Long).takeIf { it <= now + 24 * 3_600_000L } ?: 0
  return if (at(here) > at(there)) here else there
}

private val torrentId = Regex("[0-9a-zA-Z]{1,200}")
private fun sha1(text: String) = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
