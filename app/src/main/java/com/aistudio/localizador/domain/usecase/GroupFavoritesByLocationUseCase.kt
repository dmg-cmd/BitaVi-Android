package com.aistudio.localizador.domain.usecase

import com.aistudio.localizador.data.model.SavedLocation
import javax.inject.Inject

enum class FavoriteSortOrder(val label: String, val isGrouped: Boolean) {
    DATE_DESC("Más recientes primero", isGrouped = false),
    DATE_ASC("Más antiguos primero", isGrouped = false),
    LOCATION_DATE_DESC("País y Ciudad (recientes)", isGrouped = true),
    LOCATION_ALPHA("País y Ciudad (A–Z)", isGrouped = true);

    companion object {
        fun fromKey(key: String?): FavoriteSortOrder =
            entries.find { it.name == key } ?: DATE_DESC
    }
}

data class CityFavoritesGroup(
    val cityName: String,
    val locations: List<SavedLocation>
)

data class CountryFavoritesGroup(
    val countryName: String,
    val cities: List<CityFavoritesGroup>
)

class GroupFavoritesByLocationUseCase @Inject constructor() {

    operator fun invoke(
        locations: List<SavedLocation>,
        sortOrder: FavoriteSortOrder = FavoriteSortOrder.LOCATION_ALPHA
    ): List<CountryFavoritesGroup> {
        if (locations.isEmpty()) return emptyList()

        val countryGroups = locations
            .groupBy { it.country.ifBlank { "Sin País" } }
            .map { (country, countryLocations) ->
                val cityGroups = countryLocations
                    .groupBy { it.city.ifBlank { "General" } }
                    .map { (city, cityLocations) ->
                        val sortedCityLocations = if (sortOrder == FavoriteSortOrder.LOCATION_DATE_DESC) {
                            cityLocations.sortedWith(
                                compareByDescending<SavedLocation> { it.timestamp }
                                    .thenByDescending { it.id }
                            )
                        } else {
                            cityLocations.sortedBy { it.name }
                        }
                        CityFavoritesGroup(
                            cityName = city,
                            locations = sortedCityLocations
                        )
                    }
                    .let { cities ->
                        if (sortOrder == FavoriteSortOrder.LOCATION_DATE_DESC) {
                            cities.sortedWith(
                                compareByDescending<CityFavoritesGroup> { city ->
                                    city.locations.maxOfOrNull { it.timestamp } ?: 0L
                                }.thenBy { it.cityName }
                            )
                        } else {
                            cities.sortedBy { it.cityName }
                        }
                    }

                CountryFavoritesGroup(
                    countryName = country,
                    cities = cityGroups
                )
            }

        return if (sortOrder == FavoriteSortOrder.LOCATION_DATE_DESC) {
            countryGroups.sortedWith(
                compareByDescending<CountryFavoritesGroup> { country ->
                    country.cities.maxOfOrNull { city ->
                        city.locations.maxOfOrNull { it.timestamp } ?: 0L
                    } ?: 0L
                }.thenBy { it.countryName }
            )
        } else {
            countryGroups.sortedBy { it.countryName }
        }
    }

    fun sortFlat(
        locations: List<SavedLocation>,
        sortOrder: FavoriteSortOrder
    ): List<SavedLocation> {
        return when (sortOrder) {
            FavoriteSortOrder.DATE_DESC -> locations.sortedWith(
                compareByDescending<SavedLocation> { it.timestamp }
                    .thenByDescending { it.id }
            )
            FavoriteSortOrder.DATE_ASC -> locations.sortedWith(
                compareBy<SavedLocation> { it.timestamp }
                    .thenBy { it.id }
            )
            else -> locations.sortedBy { it.name.lowercase() }
        }
    }
}
