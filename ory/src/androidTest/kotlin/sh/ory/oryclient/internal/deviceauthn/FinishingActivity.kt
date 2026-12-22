package sh.ory.oryclient.internal.deviceauthn

import android.os.Bundle
import androidx.fragment.app.FragmentActivity

/** Finishes in `onCreate`, so Android destroys it without starting it. */
class FinishingActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        created = this
        finish()
    }

    companion object {
        @Volatile
        var created: FinishingActivity? = null
    }
}
