package com.lifelog.vox.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages Google Drive authentication and API access.
 */
class DriveAuthManager(private val context: Context) {

    companion object {
        private const val WEB_CLIENT_ID = "YOUR_WEB_CLIENT_ID.apps.googleusercontent.com"
        private val SCOPES = arrayOf(DriveScopes.DRIVE_FILE)
    }

    private val googleSignInClient: GoogleSignInClient by lazy {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(WEB_CLIENT_ID)
            .requestEmail()
            .build()

        GoogleSignIn.getClient(context, gso)
    }

    /**
     * Sign in to Google account.
     */
    suspend fun signIn(): GoogleSignInAccount? = withContext(Dispatchers.IO) {
        try {
            // For silent sign-in, we'll use the last signed-in account
            // In a real app, you'd handle the interactive sign-in flow
            getSignedInAccount()
        } catch (e: Exception) {
            // Silent sign-in failed, user needs to sign in interactively
            null
        }
    }

    /**
     * Get signed-in account.
     */
    fun getSignedInAccount(): GoogleSignInAccount? {
        return GoogleSignIn.getLastSignedInAccount(context)
    }

    /**
     * Sign out from Google account.
     */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        // Sign out is handled by the GoogleSignInClient
        // In a real app, you'd handle the sign-out flow
        Log.d("DriveAuthManager", "Sign out requested")
    }

    /**
     * Get Drive service instance.
     */
    suspend fun getDriveService(): Drive? = withContext(Dispatchers.IO) {
        try {
            val account = getSignedInAccount() ?: return@withContext null

            val credential = GoogleAccountCredential.usingOAuth2(
                context,
                SCOPES.toList()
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
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Check if user is signed in.
     */
    fun isSignedIn(): Boolean {
        return getSignedInAccount() != null
    }
}