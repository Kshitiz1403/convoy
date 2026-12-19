package app.convoy

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Phoning a friend from Convoy: which number, how it's called, and the buttons for it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class PhoneCallsTest {
    @get:Rule val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    // --- which number ---

    private val ravi = Fake.riders.getValue("ravi")
    private fun numbers(vararg riders: Rider, picked: Map<String, SosContact> = emptyMap()) = FriendNumbers.of(riders.toList(), "asha", picked)

    @Test fun `a friend's own number is used, and mine isn't listed`() {
        val mine = Fake.riders.getValue("asha").copy(phone = "98765 00001")
        assertEquals(mapOf("ravi" to FriendNumber("+919876500002")), numbers(mine, ravi.copy(phone = "+91 98765-00002")))
    }

    @Test fun `one picked from the contacts fills in until they share their own`() {
        val picked = mapOf("ravi" to SosContact("Ravi Bike", "(0) 98765 00003"))
        assertEquals(FriendNumber("09876500003", "Ravi Bike"), numbers(ravi, picked = picked)["ravi"])
        assertEquals(FriendNumber("9876500002"), numbers(ravi.copy(phone = "9876500002"), picked = picked)["ravi"])
        assertEquals("a useless one doesn't count", "Ravi Bike", numbers(ravi.copy(phone = "ask me"), picked = picked)["ravi"]?.pickedAs)
    }

    @Test fun `picked numbers go by Convoy ID, not by name`() {
        val other = ravi.copy(uid = "ravi2")
        assertEquals(setOf("ravi2"), numbers(ravi, other, picked = mapOf("ravi2" to SosContact("Ravi", "9876500004"))).keys)
    }

    @Test fun `a number can't be a code that changes the phone's settings`() {
        assertEquals("219876500005", FriendNumbers.dialable("*21*9876500005#"))
        assertNull(FriendNumbers.dialable("*#06#"))
        assertNull(FriendNumbers.dialable(""))
        assertNull(FriendNumbers.dialable("call me"))
    }

    @Test fun `picked numbers are remembered`() {
        val picked = mapOf("ravi" to SosContact("Ravi \"Bullet\" K", "+91 98765 00003"), "meera" to SosContact("", "98765 00006"))
        assertEquals(picked, FriendNumbers.parse(FriendNumbers.toJson(picked)))
        assertEquals(emptyMap<String, SosContact>(), FriendNumbers.parse(null))
        assertEquals(emptyMap<String, SosContact>(), FriendNumbers.parse("not json"))
    }

    // --- my own number ---

    private fun prefs(write: android.content.SharedPreferences.Editor.() -> Unit): Prefs {
        app.getSharedPreferences("convoy", Context.MODE_PRIVATE).edit().apply(write).commit()
        return Prefs(app)
    }

    @Test fun `a number taken back before the update isn't shared again`() {
        val p = prefs { putString("phone", "98765 00001").putBoolean("sosTexts", false) }
        p.forgetUnsharedPhone()
        assertEquals("", p.phone)
        p.phone = "98765 00007"
        p.forgetUnsharedPhone()
        assertEquals("only once", "98765 00007", p.phone)
    }

    @Test fun `a number shared for SOS texts stays shared, also with SOS texts off later`() {
        val p = prefs { putString("phone", "98765 00001").putBoolean("sosTexts", true) }
        p.forgetUnsharedPhone()
        p.sosTexts = false
        p.forgetUnsharedPhone()
        assertEquals("98765 00001", p.phone)
    }

    // --- calling ---

    private val screen by lazy { Robolectric.buildActivity(Activity::class.java).get() }
    private fun started(): Intent = shadowOf(app).nextStartedActivity

    @Test fun `with permission it calls straight away`() {
        shadowOf(app).grantPermissions(Manifest.permission.CALL_PHONE)
        PhoneCalls.call(screen, "+919876500002")
        val i = started()
        assertEquals(Intent.ACTION_CALL, i.action)
        assertEquals("+919876500002", i.data?.schemeSpecificPart)
        assertEquals("tel", i.data?.scheme)
    }

    @Test fun `without it the phone app opens with the number`() {
        shadowOf(app).denyPermissions(Manifest.permission.CALL_PHONE)
        PhoneCalls.call(screen, "+919876500002")
        val i = started()
        assertEquals(Intent.ACTION_DIAL, i.action)
        assertEquals("+919876500002", i.data?.schemeSpecificPart)
    }

    @Test fun `a phone that can't make calls doesn't crash`() {
        shadowOf(app).checkActivities(true)
        PhoneCalls.call(screen, "+919876500002")
        assertNull(shadowOf(app).nextStartedActivity)
    }

    // --- the buttons ---

    private val did = mutableListOf<String>()
    private val actions = object : NoActions() {
        override fun phone(uid: String) { did += "phone $uid" }
        override fun pickNumber(uid: String) { did += "pick $uid" }
    }
    private val withNumber = Fake.riding.copy(numbers = mapOf("ravi" to FriendNumber("9876500002")))

    private fun show(state: RideUiState, settings: SettingsUiState = Fake.settings, dialog: RideDialog? = null) {
        compose.mainClock.autoAdvance = false
        compose.setContent { ConvoyTheme { RideContent(state, settings, actions, FakeMap, dialog) } }
        settle()
    }

    private fun settle() = compose.mainClock.advanceTimeBy(500)

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    @Test fun `speed dial - two taps and it's calling`() {
        show(withNumber)
        tap("more")
        tap("speed_dial")
        tap("phone_Ravi")
        assertEquals(listOf("phone ravi"), did)
        compose.onNodeWithTag("call_friends").assertDoesNotExist()
    }

    @Test fun `it works before a ride too`() {
        show(Fake.notRiding.copy(numbers = withNumber.numbers))
        tap("more")
        tap("speed_dial")
        tap("phone_Ravi")
        assertEquals(listOf("phone ravi"), did)
    }

    @Test fun `a friend without a number - pick it, and the card stays for calling them`() {
        show(withNumber)
        tap("more")
        tap("speed_dial")
        tap("phone_Meera")
        assertEquals(listOf("pick meera"), did)
        compose.onNodeWithTag("call_friends").assertExists()
    }

    @Test fun `nobody to call - no button`() {
        show(Fake.riding.copy(riders = mapOf("asha" to Fake.riders.getValue("asha"))))
        compose.onNodeWithTag("speed_dial").assertDoesNotExist()
    }

    @Test fun `asks for my number until friends have it`() {
        show(withNumber)
        tap("more")
        tap("speed_dial")
        tap("phone_mine")
        compose.onNodeWithTag("settings_page").assertExists()
        compose.onNodeWithTag("my_phone").assertExists()
    }

    @Test fun `doesn't ask once I've added it`() {
        show(withNumber, Fake.settings.copy(phone = "98765 00001"), RideDialog.SpeedDial)
        compose.onNodeWithTag("call_friends").assertExists()
        compose.onNodeWithTag("phone_mine").assertDoesNotExist()
    }

    @Test fun `Call on a friend's card, also when they can't be navigated to`() {
        show(withNumber.copy(riders = Fake.riders + ("ravi" to ravi.copy(lat = null, lng = null, ts = 0))), dialog = RideDialog.Rider("ravi"))
        compose.onNodeWithTag("rider_navigate").assertIsNotEnabled()
        compose.onNodeWithTag("rider_number").assertDoesNotExist() // it's Ravi's own
        tap("rider_call")
        assertEquals(listOf("phone ravi"), did)
        compose.onNodeWithTag("rider_card").assertDoesNotExist()
    }

    @Test fun `a number picked by hand can be changed`() {
        show(Fake.riding.copy(numbers = mapOf("ravi" to FriendNumber("9876500003", "Ravi Bike"))), dialog = RideDialog.Rider("ravi"))
        compose.onNodeWithText("Calls Ravi Bike from your contacts. Change").assertExists()
        tap("rider_number")
        assertEquals(listOf("pick ravi"), did)
    }

    @Test fun `a friend's card without a number offers to add it`() {
        show(Fake.riding, dialog = RideDialog.Rider("ravi"))
        compose.onNode(hasTestTag("rider_call") and (hasText("Add number") or hasAnyDescendant(hasText("Add number")))).assertExists()
        tap("rider_call")
        assertEquals(listOf("pick ravi"), did)
    }

    @Test fun `Call on a friend's halt`() {
        show(withNumber.copy(halts = listOf(Fake.haltFromRavi)))
        tap("more")
        tap("halt_call")
        assertEquals(listOf("phone ravi"), did)
        compose.onNodeWithTag("halt_card").assertExists() // still there after the call
    }

    @Test fun `a halt from a friend without a number has no Call`() {
        show(Fake.riding.copy(halts = listOf(Fake.haltFromRavi)))
        compose.onNodeWithTag("halt_card").assertExists()
        tap("more")
        compose.onNodeWithTag("halt_call").assertDoesNotExist()
        assertTrue(did.isEmpty())
    }
}
