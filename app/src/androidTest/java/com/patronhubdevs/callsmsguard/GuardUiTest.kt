package com.patronhubdevs.callsmsguard

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.ui.MainViewModel
import com.patronhubdevs.callsmsguard.ui.logic.BadgeKind
import com.patronhubdevs.callsmsguard.ui.screens.RoleCard
import com.patronhubdevs.callsmsguard.ui.screens.StatusBadge
import com.patronhubdevs.callsmsguard.ui.screens.SwitchRow
import com.patronhubdevs.callsmsguard.ui.theme.GuardTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** REAL Compose UI and ViewModel tests (device/emulator only). */
@RunWith(AndroidJUnit4::class)
class GuardUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun badgeShowsItsTextInLightAndDarkThemes() {
        var dark by mutableStateOf(false)
        rule.setContent { GuardTheme(darkTheme = dark) { StatusBadge("Active", BadgeKind.OK) } }
        rule.onNodeWithText("Active").assertIsDisplayed()
        rule.runOnUiThread { dark = true }
        rule.onNodeWithText("Active").assertIsDisplayed()
    }

    @Test fun switchRowTogglesOnClick() {
        var checked by mutableStateOf(false)
        rule.setContent { GuardTheme { SwitchRow("Block withheld numbers", "Calls with no caller ID.", checked) { checked = it } } }
        rule.onNodeWithText("Block withheld numbers").performClick()
        assertTrue(checked)
    }

    @Test fun roleCardOffersTheRoleRequestOnlyWhenTheRoleIsMissing() {
        var requested = 0
        var role by mutableStateOf(RoleState.NOT_HELD)
        rule.setContent {
            GuardTheme {
                RoleCard("SMS protection", ProtectionStatusEvaluator.evaluate(Capability.SMS, true, role), canRequest = true) { requested++ }
            }
        }
        rule.onNodeWithText("SMS protection is not active").assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").performClick()
        assertEquals(1, requested)
        // Role granted: the same card now reports active and offers settings instead.
        rule.runOnUiThread { role = RoleState.HELD }
        rule.onNodeWithText("SMS protection is active").assertIsDisplayed()
        rule.onNodeWithText("Manage in Android settings").assertIsDisplayed()
        // Role revoked again: protection is reported inactive immediately.
        rule.runOnUiThread { role = RoleState.NOT_HELD }
        rule.onNodeWithText("SMS protection is not active").assertIsDisplayed()
    }

    @Test fun mainViewModelPublishesSettingsUpdates() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        lateinit var vm: MainViewModel
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            vm = ViewModelProvider(ViewModelStore(), ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        val original = vm.settings.value.blockHiddenNumbers
        InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.update { it.copy(blockHiddenNumbers = !original) } }
        val deadline = System.currentTimeMillis() + 5_000
        while (vm.settings.value.blockHiddenNumbers == original && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(!original, vm.settings.value.blockHiddenNumbers)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.update { it.copy(blockHiddenNumbers = original) } }
    }
}
