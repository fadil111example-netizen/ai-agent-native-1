package id.agent.app

import android.app.Application
import id.agent.app.core.AppContainer

/** Kelas Application: menyiapkan satu container dependensi untuk seluruh proses. */
class AgentApp : Application() {
    val container: AppContainer by lazy { AppContainer.from(this) }

    override fun onCreate() {
        super.onCreate()
        // Sentuh container lebih awal agar database & preferensi siap sebelum UI tampil.
        container
    }
}
