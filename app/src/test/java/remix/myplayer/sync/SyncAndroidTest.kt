package remix.myplayer.sync

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import remix.myplayer.ui.appwidgets.BaseAppwidget

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [SyncAndroidTest.WidgetShadow::class])
abstract class SyncAndroidTest {
  // Widget icon dimensions require App.context before a test Application is ready.
  @Implements(BaseAppwidget::class, isInAndroidSdk = false)
  class WidgetShadow {
    companion object {
      @JvmStatic @Implementation fun __staticInitializer__() = Unit
    }
  }
}
