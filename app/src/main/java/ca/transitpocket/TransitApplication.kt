package ca.transitpocket

import android.app.Application
import ca.transitpocket.data.*

class TransitApplication : Application() {
    val schedules by lazy { GenerationStore(this) }
    val users by lazy { UserStore(this) }
    val updater by lazy { FeedUpdater(this, schedules) }
}
