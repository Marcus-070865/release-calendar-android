package com.example.releasetracker

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

enum class StreamingProvider(val label: String, val tmdbId: String?, val watchRegion: String = "US", val isUk: Boolean = false) {
    ALL("All Platforms", null, "US", true),
    SKY("Sky / NOW (UK)", "130|29|39", "GB", true),
    BBC("BBC iPlayer", "38", "GB", true),
    ITVX("ITVX", "41", "GB", true),
    CH4("Channel 4", "103", "GB", true),
    NETFLIX("Netflix", "8", "US", true),
    PRIME("Prime / Amazon VOD", "9|10", "US", true),
    DISNEY("Disney+", "337", "US", true),
    MAX("Max", "1899", "US", false),
    HULU("Hulu", "15", "US", false),
    APPLE_TV("Apple TV", "350|2", "US", true),
    PARAMOUNT("Paramount+", "531", "US", false),
    PEACOCK("Peacock", "386", "US", false)
}

data class MediaResponse(val results: List<MediaItem>)
data class ReleaseDatesResponse(val results: List<CountryRelease>)
data class CountryRelease(val iso_3166_1: String, val release_dates: List<ReleaseDateEntry>)
data class ReleaseDateEntry(val release_date: String, val type: Int, val note: String? = null)

data class MediaItem(
    val id: Int, val title: String? = null, val name: String? = null,
    val release_date: String? = null, val first_air_date: String? = null,
    val poster_path: String? = null, val backdrop_path: String? = null,
    val media_type: String? = null, val genre_ids: List<Int> = emptyList(),
    val overview: String = "", val digitalDate: String? = null, val blurayDate: String? = null,
    val tvStatusBadge: String? = null, val tvEpisodeLabel: String? = null,
    val isSeasonFinale: Boolean = false, val overrideSortDate: String? = null, val overridePosterPath: String? = null
) {
    val displayTitle: String get() = title ?: name ?: "Untitled"
    val rawSortDate: String get() = overrideSortDate ?: release_date?.takeIf { it.isNotBlank() } ?: first_air_date?.takeIf { it.isNotBlank() } ?: "9999-99-99"
    val displayDate: String get() = if (rawSortDate == "9999-99-99") "TBA" else formatUkDate(rawSortDate)
    val fullPosterUrl: String? get() {
        val raw = (overridePosterPath ?: poster_path ?: backdrop_path)?.takeIf { it.isNotBlank() } ?: return null
        return if (raw.startsWith("http")) raw else  "https://image.tmdb.org/t/p/w500$raw" }
}

fun formatUkDate(isoDate: String?): String {
    if (isoDate.isNullOrBlank()) return "TBA"
    val p = isoDate.take(10).split("-")
    return if (p.size == 3) "${p[2]}-${p[1]}-${p[0]}" else isoDate
}

interface TmdbService {
    @GET("{mediaType}/{id}/videos") suspend fun getVideos(@Path("mediaType") mediaType: String, @Path("id") id: Int, @Query("api_key") apiKey: String): VideoResponse

    @GET("discover/movie")
    suspend fun getUkCinemaMovies(@Query("api_key") apiKey: String, @Query("region") region: String = "GB", @Query("with_release_type") releaseType: String = "3|2", @Query("release_date.gte") startDate: String, @Query("release_date.lte") endDate: String, @Query("sort_by") sortBy: String = "popularity.desc", @Query("page") page: Int = 1): MediaResponse

    @GET("movie/{movie_id}/release_dates")
    suspend fun getMovieReleaseDates(@Path("movie_id") movieId: Int, @Query("api_key") apiKey: String): ReleaseDatesResponse

    @GET("discover/movie")
    suspend fun getUsDigitalMovies(@Query("api_key") apiKey: String, @Query("region") region: String = "US", @Query("watch_region") watchRegion: String = "US", @Query("with_release_type") releaseType: String = "4", @Query("with_watch_providers") providerId: String? = null, @Query("with_watch_monetization_types") monetizationTypes: String? = null, @Query("release_date.gte") startDate: String, @Query("release_date.lte") endDate: String, @Query("sort_by") sortBy: String = "popularity.desc", @Query("page") page: Int = 1): MediaResponse

    @GET("discover/tv")
    suspend fun getTvPremieres(
        @Query("api_key") apiKey: String,
        @Query("watch_region") watchRegion: String = "US",
        @Query("with_origin_country") originCountry: String? = null,
        @Query("with_watch_providers") providerId: String? = null,
        @Query("air_date.gte") startDate: String,
        @Query("air_date.lte") endDate: String,
        @Query("with_original_language") language: String = "en",
        @Query("without_genres") withoutGenres: String = "10763,10764,10766,10767",
        @Query("sort_by") sortBy: String = "popularity.desc",
        @Query("page") page: Int = 1
    ): MediaResponse

    @GET("tv/{tv_id}")
    suspend fun getTvDetails(@Path("tv_id") tvId: Int, @Query("api_key") apiKey: String): TvDetailsResponse

    @GET("tv/{tv_id}/images")
    suspend fun getTvImages(@Path("tv_id") tvId: Int, @Query("api_key") apiKey: String): ImagesResponse

    @GET("movie/{movie_id}/images")
    suspend fun getMovieImages(@Path("movie_id") movieId: Int, @Query("api_key") apiKey: String): ImagesResponse

    @GET("movie/{movie_id}/external_ids")
    suspend fun getMovieExternalIds(@Path("movie_id") movieId: Int, @Query("api_key") apiKey: String): ExternalIdsResponse

    @GET("tv/{tv_id}/external_ids")
    suspend fun getTvExternalIds(@Path("tv_id") tvId: Int, @Query("api_key") apiKey: String): ExternalIdsResponse

    @GET("tv/{tv_id}/season/{season_number}")
    suspend fun getTvSeasonDetails(@Path("tv_id") tvId: Int, @Path("season_number") seasonNumber: Int, @Query("api_key") apiKey: String): TvSeasonResponse

    @GET("search/multi")
    suspend fun searchMedia(@Query("api_key") apiKey: String, @Query("query") query: String): MediaResponse
}

data class TvDetailsResponse(val poster_path: String? = null, val backdrop_path: String? = null, val next_episode_to_air: EpisodeInfo?, val last_episode_to_air: EpisodeInfo?, val seasons: List<SeasonSummary>? = null)
data class ImagesResponse(val posters: List<ImageEntry> = emptyList(), val backdrops: List<ImageEntry> = emptyList())
data class ImageEntry(val file_path: String)
data class ExternalIdsResponse(val imdb_id: String? = null)
data class TvSeasonResponse(val season_number: Int?, val episodes: List<EpisodeInfo>? = null)
data class EpisodeInfo(val air_date: String?, val season_number: Int?, val episode_number: Int?, val episode_type: String? = null, val still_path: String? = null)
data class SeasonSummary(val season_number: Int, val episode_count: Int, val poster_path: String? = null)

object TmdbClient {
    val api: TmdbService by lazy {
        Retrofit.Builder().baseUrl("https://api.themoviedb.org/3/").addConverterFactory(GsonConverterFactory.create()).build().create(TmdbService::class.java)
    }
}

data class VideoResponse(val results: List<VideoItem>)
data class VideoItem(val key: String, val site: String, val type: String, val official: Boolean = false)
