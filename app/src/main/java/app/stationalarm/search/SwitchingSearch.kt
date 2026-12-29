package app.stationalarm.search

import android.util.Log
import app.stationalarm.map.LatLon
import app.stationalarm.map.Provider
import app.stationalarm.map.ProviderSwitch
import app.stationalarm.trip.TAG
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Searches with the current provider. When Google fails, the same search goes on with OpenStreetMap. */
class SwitchingSearch(
    private val provider: ProviderSwitch,
    private val google: PlaceSearch,
    private val osm: PlaceSearch,
    private val isOnline: () -> Boolean,
    private val onGoogleFailed: (limitReached: Boolean) -> Unit,
) : PlaceSearch {

    override fun suggest(text: String, near: LatLon?): Flow<List<Place>> = flow {
        if (provider.current == Provider.GOOGLE) {
            try {
                emitAll(google.suggest(text, near))
                return@flow
            } catch (e: SearchException) {
                giveUpOnGoogle(e)
            }
        }
        emitAll(osm.suggest(text, near))
    }

    /** OpenStreetMap does not know Google's results, so after a failure the user has to search again. */
    override suspend fun locate(place: Place): LatLon = place.point ?: try {
        google.locate(place)
    } catch (e: SearchException) {
        giveUpOnGoogle(e)
        throw e
    }

    private fun giveUpOnGoogle(error: SearchException) {
        Log.w(TAG, "Google search failed", error)
        if (!isOnline()) throw error // Without internet, OpenStreetMap would not work either.
        onGoogleFailed(error.limitReached)
    }
}
