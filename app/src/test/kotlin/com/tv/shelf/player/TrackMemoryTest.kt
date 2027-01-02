package com.tv.shelf.player

import com.tv.shelf.player.player.TrackTraits
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackMemoryTest {
  @Test fun knowsHindi() {
    val hindi = listOf(TrackTraits("hi", null), TrackTraits("hin", "DDP 5.1"), TrackTraits("hi-IN", null), TrackTraits(null, "Hindi 5.1"), TrackTraits("und", "HINDI"))
    val others = listOf(TrackTraits("en", "English"), TrackTraits("en", "Not Hindi"), TrackTraits(null, null), TrackTraits("und", "Tamil"))
    assertEquals(hindi, (hindi + others).filter { it.isFavorite })
  }
}
