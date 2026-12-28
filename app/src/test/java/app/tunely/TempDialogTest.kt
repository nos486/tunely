package app.tunely

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.tunely.ui.Field
import app.tunely.ui.IconAction
import app.tunely.ui.MainActivity
import app.tunely.ui.SubscriptionDialog
import app.tunely.ui.TnIcons
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.test.core.app.ApplicationProvider

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class TempDialogTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Before fun start() {
        Host.current = object : Host by AndroidHost(ApplicationProvider.getApplicationContext<Application>()) {
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(data: ByteArray) = data
        }
        app.tunely.data.Store.init()
        app.tunely.geo.GeoRules.init()
    }
    private fun run(c: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).onActivity { (it as ComponentActivity).setContent { c() } }
        repeat(3) { compose.mainClock.advanceTimeBy(200); compose.waitForIdle() }
    }
    @Test fun a_plainMaterial() = run { AlertDialog({}, {}, text = { TextField("x", {}) }) }
    @Test fun b_plainMaterialTwo() = run { AlertDialog({}, {}, text = { Column { TextField("x", {}); TextField("x", {}) } }) }
    @Test fun c_fieldNoIcon() = run { AlertDialog({}, {}, text = { Field("x", {}) }) }
    @Test fun d_fieldIcon() = run { AlertDialog({}, {}, text = { Field("x", {}, trailingIcon = { IconAction(TnIcons.Qr, "q", {}) }) }) }
    @Test fun e_subscription() = run { SubscriptionDialog(null, "https://a.example.com/x", {}, { _, _ -> }) }
    @Test fun f_noField() = run { AlertDialog({}, {}, text = { Text("x") }) }
}
