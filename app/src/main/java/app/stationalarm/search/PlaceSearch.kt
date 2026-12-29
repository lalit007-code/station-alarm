package app.stationalarm.search

import app.stationalarm.map.LatLon
import java.io.IOException
import kotlinx.coroutines.flow.Flow

/** A search result. Google sends its [point] only when it is asked for, see [PlaceSearch.locate]. */
data class Place(
    val name: String,
    val detail: String,
    val point: LatLon?,
    val isStation: Boolean = false,
    val id: String = "",
) {
    /** Google does not allow apps to keep its places. */
    val isFromGoogle: Boolean
        get() = id.isNotEmpty()
}

interface PlaceSearch {
    /** Sends one or more lists, each more complete than the one before. Can throw [SearchException]. */
    fun suggest(text: String, near: LatLon?): Flow<List<Place>>

    /** Where a result is. Can throw [SearchException]. */
    suspend fun locate(place: Place): LatLon
}

/** The search did not work. [limitReached] means that Google's daily limit is used up. */
class SearchException(message: String, val limitReached: Boolean = false, cause: Throwable? = null) :
    IOException(message, cause)
