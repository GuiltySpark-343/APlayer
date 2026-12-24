package remix.myplayer

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import remix.myplayer.ui.appwidgets.BaseAppwidget

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [ReportTest.WidgetShadow::class])
abstract class ReportTest {
  // Robolectric registers widget receivers before App.onCreate. Skip their unrelated
  // static icon sizing, which needs App.context even when using a plain test Application.
  @Implements(BaseAppwidget::class, isInAndroidSdk = false)
  class WidgetShadow {
    companion object {
      @JvmStatic @Implementation fun __staticInitializer__() = Unit
    }
  }
}
