package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceSearchTest {
    private val pune = Fix(18.52, 73.85)
    private val dmartPune = Place(18.50, 73.83, "DMart, Karve Nagar, Pune")
    private val goa = Place(15.49, 73.83, "Goa")                       // ~450 km: a ride
    private val shellScotland = Place(55.86, -3.96, "Shell, Airdrie")  // ~7,600 km: not a ride

    @Test fun `drops other-continent matches when closer ones exist`() {
        assertEquals(listOf(dmartPune, goa), PlaceSearch.withinReach(listOf(dmartPune, shellScotland, goa), pune))
    }

    @Test fun `keeps far matches if nothing is within reach`() {
        assertEquals(listOf(shellScotland), PlaceSearch.withinReach(listOf(shellScotland), pune))
    }

    @Test fun `without a location everything is kept, up to the limit`() {
        val many = List(12) { dmartPune.copy(label = "DMart $it") }
        assertEquals(8, PlaceSearch.withinReach(many, near = null).size)
    }
}
