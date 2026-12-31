package com.tv.shelf.player.files

import com.hierynomus.mserref.NtStatus
import com.tv.shelf.player.smb.NotDeletable
import com.tv.shelf.player.smb.apiStatus
import java.io.FileNotFoundException
import java.io.IOException

/** Says in the words of the viewer why something on [pc] did not work. */
fun explain(e: IOException, pc: String): String = when (val status = e.apiStatus()) {
  null -> if (e is NotPossible || e is NotDeletable) e.message!! else if (e is FileNotFoundException) "It is not there any more." else "$pc is not answering."
  NtStatus.STATUS_ACCESS_DENIED -> "$pc does not let this account do that. To change files, open Advanced Sharing for the drive on the PC, then Permissions, and tick “Change”."
  NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_DELETE_PENDING -> "Something is using it, on $pc or on another device. Close it there and try again."
  NtStatus.STATUS_CANNOT_DELETE -> "It is write-protected on $pc."
  NtStatus.STATUS_DIRECTORY_NOT_EMPTY -> "The folder is not empty yet. Something in it is still in use, or was added in the meantime."
  NtStatus.STATUS_OBJECT_NAME_COLLISION -> "There is something with this name already."
  NtStatus.STATUS_OBJECT_NAME_INVALID -> "Windows does not allow this name."
  NtStatus.STATUS_DISK_FULL -> "The drive is full."
  NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_FILE_DELETED -> "It is not there any more."
  else -> "$pc answered with an error (${status.name})."
}
