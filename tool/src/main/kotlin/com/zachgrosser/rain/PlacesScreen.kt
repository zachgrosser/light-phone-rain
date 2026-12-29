package com.zachgrosser.rain

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// place is null for wherever the user is.
data class PlaceChoice(val place: Place?)

class PlacesViewModel(private val store: Store) : LightViewModel<PlaceChoice>() {
    val places: StateFlow<List<Place>?> = store.places.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // onSaved closes the screen, which would cancel a save that's still running
    fun add(place: Place, onSaved: () -> Unit) {
        viewModelScope.launch {
            store.addPlace(place)
            onSaved()
        }
    }

    fun remove(place: Place) {
        viewModelScope.launch { store.removePlace(place) }
    }
}

class PlacesScreen(sealedActivity: SealedLightActivity) :
    LightScreen<PlaceChoice, PlacesViewModel>(sealedActivity) {
    override val viewModelClass = PlacesViewModel::class.java

    override fun createViewModel() = PlacesViewModel(Store(lightContext.dataStore))

    // The SDK's fallback editor calls back before it closes, so a screen opened from there would be
    // closed in its place. Content opens the search once this screen is showing again.
    private var query by mutableStateOf<String?>(null)

    private fun askForPlace() {
        editText(
            title = "Add a place",
            text = "",
            singleLine = true,
            submitIcon = LightIcons.SEARCH,
        ) { result ->
            query = (result as? LightTextEditResult.Submitted)?.text?.trim()?.ifEmpty { null }
        }
    }

    @Composable
    override fun Content() {
        val places by viewModel.places.collectAsState()
        LaunchedEffect(query) {
            val name = query ?: return@LaunchedEffect
            query = null
            navigateTo({ PlaceSearchScreen(it, name) }) { place ->
                viewModel.add(place) { goBack(PlaceChoice(place)) }
            }
        }
        DrizzleTheme {
            val saved = places ?: return@DrizzleTheme
            PlacesContent(
                places = saved,
                onBack = { goBack() },
                onSelect = { goBack(PlaceChoice(it)) },
                onAdd = ::askForPlace,
                onRemove = {
                    navigateTo({ ChoiceScreen(it, "Remove a place", saved.map(Place::fullName)) }) { choice ->
                        choice?.let { viewModel.remove(saved[it]) }
                    }
                },
            )
        }
    }
}

@Composable
fun PlacesContent(
    places: List<Place>,
    onBack: () -> Unit,
    onSelect: (Place?) -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
) {
    PlaceList(title = "Places", onBack = onBack) {
        PlaceRow("Here", "Rain alerts are for here") { onSelect(null) }
        places.forEach { place -> PlaceRow(place.name, place.region) { onSelect(place) } }
        PlaceRow("Add a place", "", onAdd)
        if (places.isNotEmpty()) PlaceRow("Remove a place", "", onRemove)
    }
}

sealed interface SearchState {
    data object Loading : SearchState
    data class Found(val places: List<Place>) : SearchState
    data class Problem(val text: String) : SearchState
}

class PlaceSearchViewModel(query: String) : LightViewModel<Place>() {
    private val _state = MutableStateFlow<SearchState>(SearchState.Loading)
    val state: StateFlow<SearchState> = _state

    init {
        viewModelScope.launch {
            _state.value = OpenMeteo.searchPlaces(query).fold(
                onSuccess = {
                    if (it.isEmpty()) SearchState.Problem("No place found for “$query”.") else SearchState.Found(it)
                },
                onFailure = { SearchState.Problem(problemText(it)) },
            )
        }
    }
}

class PlaceSearchScreen(sealedActivity: SealedLightActivity, private val query: String) :
    LightScreen<Place, PlaceSearchViewModel>(sealedActivity) {
    override val viewModelClass = PlaceSearchViewModel::class.java

    override fun createViewModel() = PlaceSearchViewModel(query)

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsState()
        DrizzleTheme { PlaceSearchContent(state, onBack = { goBack() }, onSelect = { goBack(it) }) }
    }
}

@Composable
fun PlaceSearchContent(state: SearchState, onBack: () -> Unit, onSelect: (Place) -> Unit) {
    if (state is SearchState.Found) {
        PlaceList(title = "Add a place", onBack = onBack) {
            state.places.forEach { place -> PlaceRow(place.name, place.region) { onSelect(place) } }
        }
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Add a place"))
        Message(if (state is SearchState.Problem) state.text else "Searching…")
    }
}

@Composable
private fun PlaceList(title: String, onBack: () -> Unit, rows: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = backButton(onBack),
            center = LightTopBarCenter.Text(title),
            modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
        )
        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 1f.gridUnitsAsDp()),
        ) {
            rows()
        }
    }
}

@Composable
private fun PlaceRow(name: String, detail: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 0.5f.gridUnitsAsDp()),
    ) {
        LightText(text = name, variant = LightTextVariant.Copy)
        if (detail.isNotEmpty()) LightText(text = detail, variant = LightTextVariant.Detail, lighten = true)
    }
}
