package com.example.releasetracker

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

enum class StreamingProvider(val label: String, val tmdbId: String?, val watchRegion: String = "US") {
    ALL("All Platforms", null, "US"),
    SKY("Sky VOD / Store (UK)", "130|29|39", "GB"),
    NETFLIX("Netflix", "8", "US"),
    PRIME("Prime / Amazon VOD", "9|10", "US"),
    DISNEY("Disney+", "337", "US"),
    MAX("Max", "1899", "US"),
    HULU("Hulu", "15", "US"),
    APPLE_TV("Apple TV", "350|2", "US"),
    PARAMOUNT("Paramount+", "531", "US"),
    PEACOCK("Peacock", "386", "US")
}

data class MediaResponse(val results: List<MediaItem>)

data class ReleaseDatesResponse(val results: List<CountryRelease>)
data class CountryRelease(val iso_3166_1: String, val release_dates: List<ReleaseDateEntry>)
data class ReleaseDateEntry(val release_date: String, val type: Int)

data class MediaItem(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    val release_date: String? = null,
    val first_air_date: String? = null,
    val poster_path: String? = null,
    val media_type: String? = null,
    val overview: String = "",
    val digitalDate: String? = null,
    val blurayDate: String? = null
) {
    val displayTitle: String get() = title ?: name ?: "Untitled"
    val displayDate: String get() = release_date?.takeIf { it.isNotBlank() } ?: first_air_date?.takeIf { it.isNotBlank() } ?: "TBA"
    val fullPosterUrl: String? get() = poster_path?.let { "https://image.tmdb.org/t/p/w500$it" }
}

interface TmdbService {
    @GET("discover/movie")
    suspend fun getUkCinemaMovies(
        @Query("api_key") apiKey: String,
        @Query("region") region: String = "GB",
        @Query("with_release_type") releaseType: Int = 3,
        @Query("primary_release_date.gte") startDate: String,
        @Query("primary_release_date.lte") endDate: String,
        @Query("sort_by") sortBy: String = "primary_release_date.asc"
    ): MediaResponse

    @GET("movie/{movie_id}/release_dates")
    suspend fun getMovieReleaseDates(
        @Path("movie_id") movieId: Int,
        @Query("api_key") apiKey: String
    ): ReleaseDatesResponse

    @GET("discover/movie")
    suspend fun getUsDigitalMovies(
        @Query("api_key") apiKey: String,
        @Query("region") region: String = "US",
        @Query("watch_region") watchRegion: String = "US",
        @Query("with_release_type") releaseType: String = "4",
        @Query("with_watch_providers") providerId: String? = null,
        @Query("with_watch_monetization_types") monetizationTypes: String? = "flatrate|rent|buy",
        @Query("release_date.gte") startDate: String,
        @Query("release_date.lte") endDate: String,
        @Query("sort_by") sortBy: String = "first_air_date.asc"
    ): MediaResponse

    @GET("discover/tv")
    suspend fun getUsTvPremieres(
        @Query("api_key") apiKey: String,
        @Query("watch_region") watchRegion: String = "US",
        @Query("with_watch_providers") providerId: String? = null,
        @Query("first_air_date.gte") startDate: String,
        @Query("first_air_date.lte") endDate: String,
        @Query("sort_by") sortBy: String = "first_air_date.asc"
    ): MediaResponse

    @GET("search/multi")
    suspend fun searchMedia(
        @Query("api_key") apiKey: String,
        @Query("query") query: String
    ): MediaResponse
}

object TmdbClient {
    val api: TmdbService by lazy {
        Retrofit.Builder().baseUrl("https://api.themoviedb.org/3/").addConverterFactory(GsonConverterFactory.create()).build().create(TmdbService::class.java)
    }
}
