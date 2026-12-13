package com.lifelog.vox.sync

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.android.gms.tasks.Tasks
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.lifelog.vox.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages Google Drive authentication and API access.
 *
 * The OAuth web client id comes from [R.string.drive_web_client_id], filled in
 * at build time from `local.properties` (see docs/drive_setup.md); until it is
 * configured, [isConfigured] is false and the settings screen says so instead
 * of failing at sign-in time.
 */
class DriveAuthManager(private val context: Context) {

    companion object {
        private const val TAG = "DriveAuthManager"
        private val SCOPES = listOf(DriveScopes.DRIVE_FILE)
    }

    private val webClientId: String get() = context.getString(R.string.drive_web_client_id)

    /** True once a real client id is configured, placeholder excluded. */
    val isConfigured: Boolean
        get() = webClientId.isNotBlank() && !webClientId.startsWith("YOUR_")

    private val googleSignInClient: GoogleSignInClient by lazy {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()

        GoogleSignIn.getClient(context, gso)
    }

    /** Intent for the interactive Google sign-in, launched by the host activity. */
    fun signInIntent(): Intent = googleSignInClient.signInIntent

    /**
     * Complete a sign-in started by [signInIntent]. Returns null when the user
     * backed out or the result was unusable.
     */
    suspend fun completeSignIn(result: Intent?): GoogleSignInAccount? =
        withContext(Dispatchers.IO) {
            try {
                // The play-services result is a Task; block on it here (IO)
                // rather than dragging Task callbacks through the ViewModel.
                Tasks.await(GoogleSignIn.getSignedInAccountFromIntent(result))
            } catch (e: Exception) {
                Log.w(TAG, "Sign-in result unusable", e)
                null
            }
        }

    /**
     * Get signed-in account, or null when nobody has signed in on this device.
     */
    fun getSignedInAccount(): GoogleSignInAccount? =
        GoogleSignIn.getLastSignedInAccount(context)

    /**
     * Sign out of the Google account this app knows about.
     */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        try {
            googleSignInClient.signOut()
        } catch (e: Exception) {
            Log.w(TAG, "Sign-out failed", e)
        }
    }

    /**
     * Get a Drive service for the signed-in account. Exceptions propagate: the
     * caller decides whether they mean "not signed in", "needs consent" or
     * "network trouble".
     */
    suspend fun getDriveService(): Drive? = withContext(Dispatchers.IO) {
        val account = getSignedInAccount() ?: return@withContext null

        val credential = GoogleAccountCredential.usingOAuth2(
            context,
            SCOPES
        ).apply {
            selectedAccount = account.account
        }

        Drive.Builder(
            NetHttpTransport(),
            GsonFactory.getDefaultInstance(),
            credential
        )
            .setApplicationName("Lifelog Vox")
            .build()
    }

    /**
     * Check if user is signed in.
     */
    fun isSignedIn(): Boolean {
        return getSignedInAccount() != null
    }
}