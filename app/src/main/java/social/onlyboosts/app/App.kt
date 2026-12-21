package social.onlyboosts.app

import android.app.Application

/** The app's process, before any screen or the radio's service: only what must be in place from the first moment. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ProblemReport.install(this)
        social.onlyboosts.app.backup.Backup.start(this)
    }
}
