package com.tv.shelf.player.movies

import java.io.IOException
import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

/**
 * The Movie Database: descriptions, pictures and ratings.
 * This product uses the TMDB API but is not endorsed or certified by TMDB.
 */
class Tmdb(private val token: String) {
  /** Null when TMDB has nothing that surely is [title]. Blocks. */
  fun find(title: String, year: Int?, isShow: Boolean): MovieInfo? {
    // Asking with the year first keeps remakes apart. The year in a file name can be off, so then without.
    val years = if (year != null) listOf(year, null) else listOf(null)
    return years.firstNotNullOfOrNull { asked -> pick(search(title, asked, isShow), title, year, isShow) }
      // The year in an episode's name may be that of its season instead of the show's first.
      ?: if (isShow && year != null) pick(search(title, null, isShow), title, null, isShow) else null
  }

  private fun search(title: String, year: Int?, isShow: Boolean): String {
    val kind = if (isShow) "tv" else "movie"
    val yearQuery = if (year == null) "" else if (isShow) "&first_air_date_year=$year" else "&year=$year"
    val url = "https://api.themoviedb.org/3/search/$kind?include_adult=false&language=en-US&query=${URLEncoder.encode(title, "UTF-8")}$yearQuery"
    return Http.request("TMDB", url, mapOf("Authorization" to "Bearer $token", "Accept" to "application/json")).decodeToString()
  }

  companion object {
    private const val MIN_VOTES = 5

    /** The best result, but none rather than a wrong one: the title has to match, and the year if both have one. */
    internal fun pick(answer: String, title: String, year: Int?, isShow: Boolean): MovieInfo? = try {
      fun plain(s: String) = s.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }
      val wanted = plain(title)
      val matches = JSONObject(answer).getJSONArray("results").objects().filter { result ->
        val names = (if (isShow) listOf("name", "original_name") else listOf("title", "original_title")).map { plain(result.optString(it)) }
        val released = result.year(isShow)
        wanted.isNotEmpty() && names.any { it == wanted } && (year == null || released == null || abs(released - year) <= 1)
      }
      // TMDB sorts by relevance and popularity already.
      matches.minByOrNull { if (year != null && it.year(isShow) == year) 0 else 1 }?.let { result ->
        MovieInfo(
          title = result.getString(if (isShow) "name" else "title"),
          year = result.year(isShow),
          description = result.text("overview").orEmpty(),
          rating = result.optDouble("vote_average").takeIf { it > 0 && result.optInt("vote_count") >= MIN_VOTES },
          poster = result.text("poster_path"),
          backdrop = result.text("backdrop_path"),
        )
      }
    } catch (e: JSONException) {
      throw IOException("TMDB sent an unexpected answer", e)
    }

    private fun JSONObject.year(isShow: Boolean) = optString(if (isShow) "first_air_date" else "release_date").take(4).toIntOrNull()
    private fun JSONObject.text(name: String) = if (isNull(name)) null else optString(name).ifEmpty { null }
  }
}
