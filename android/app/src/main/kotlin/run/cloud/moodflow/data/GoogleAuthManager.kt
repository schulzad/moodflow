package run.cloud.moodflow.data

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

data class CloudAuthAccount(
  val uid: String,
  val email: String?,
  val displayName: String?,
) {
  val firstName: String?
    get() = displayName?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }
}

sealed interface SignInOutcome {
  data class Success(val account: CloudAuthAccount) : SignInOutcome
  data object Cancelled : SignInOutcome
  data class Error(val message: String) : SignInOutcome
}

/**
 * Manages optional Google Sign-In via Android Credential Manager + Firebase Auth.
 * MoodFlow never requires sign-in on launch; this only runs when the user explicitly opts in.
 */
class GoogleAuthManager(context: Context) {
  private val appContext = context.applicationContext
  private val firebaseAuth: FirebaseAuth = Firebase.auth

  private val _account = MutableStateFlow(firebaseAuth.currentUser?.toAccount())
  val account: StateFlow<CloudAuthAccount?> = _account.asStateFlow()

  private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
    _account.value = auth.currentUser?.toAccount()
  }

  init {
    firebaseAuth.addAuthStateListener(authStateListener)
  }

  fun currentUid(): String? = firebaseAuth.currentUser?.uid

  suspend fun signInWithGoogle(activity: Activity): SignInOutcome {
    firebaseAuth.currentUser?.toAccount()?.let { existing ->
      _account.value = existing
      return SignInOutcome.Success(existing)
    }

    val webClientId = resolveWebClientId()
    if (webClientId.isNullOrBlank()) {
      Log.w(TAG, "Missing default_web_client_id string resource from google-services.json")
      return SignInOutcome.Error(
        "Google Sign-In isn't configured in this build yet. Your entries still stay safely on this phone.",
      )
    }

    return try {
      val credentialManager = CredentialManager.create(activity)
      val googleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
      val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleOption)
        .build()

      val response = credentialManager.getCredential(
        request = request,
        context = activity,
      )
      val credential = response.credential
      if (credential !is CustomCredential ||
        credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
      ) {
        Log.w(TAG, "Unexpected credential type returned: ${credential.type}")
        return SignInOutcome.Error(
          "Could not complete Google Sign-In right now. Your entries are still safely saved on this phone.",
        )
      }

      val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
      val authResult = firebaseAuth
        .signInWithCredential(GoogleAuthProvider.getCredential(googleIdToken, null))
        .await()
      val signedIn = authResult.user?.toAccount()
      if (signedIn != null) {
        _account.value = signedIn
        SignInOutcome.Success(signedIn)
      } else {
        SignInOutcome.Error(
          "Could not finish connecting Cloud Sync right now. Your entries remain safely on this phone.",
        )
      }
    } catch (_: GetCredentialCancellationException) {
      // Closing the Google account chooser is a normal user choice, never an error.
      SignInOutcome.Cancelled
    } catch (e: NoCredentialException) {
      Log.w(TAG, "No Google credential available on device", e)
      SignInOutcome.Error(
        "No Google account was available on this phone. Add a Google account in Android Settings, or keep using MoodFlow locally.",
      )
    } catch (e: GoogleIdTokenParsingException) {
      Log.w(TAG, "Failed parsing Google ID token", e)
      SignInOutcome.Error(
        "Could not read the Google sign-in token. Please try again—your entries are still saved on this phone.",
      )
    } catch (e: GetCredentialException) {
      Log.w(TAG, "Credential Manager sign-in failed: ${e.type} - ${e.errorMessage}", e)
      SignInOutcome.Error(
        "Could not connect Google Cloud Sync right now. If this is a fresh build, make sure its signing SHA-1 is added in Firebase. Your entries stay safely on this phone.",
      )
    } catch (e: FirebaseAuthException) {
      Log.w(TAG, "FirebaseAuth signInWithCredential failed: ${e.errorCode}", e)
      SignInOutcome.Error(
        "Could not connect Google Cloud Sync right now. Your entries stay safely on this phone.",
      )
    } catch (e: Exception) {
      Log.w(TAG, "Unexpected Google Sign-In failure", e)
      SignInOutcome.Error(
        "Could not connect Google Cloud Sync right now. Your entries stay safely on this phone.",
      )
    }
  }

  suspend fun signOut() {
    firebaseAuth.signOut()
    _account.value = null
    runCatching {
      CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
    }.onFailure { err ->
      Log.w(TAG, "Credential state clear failed during sign-out", err)
    }
  }

  private fun resolveWebClientId(): String? {
    val resId = appContext.resources.getIdentifier(
      "default_web_client_id",
      "string",
      appContext.packageName,
    )
    if (resId == 0) return null
    return runCatching { appContext.getString(resId) }.getOrNull()?.trim()
  }

  private fun FirebaseUser.toAccount(): CloudAuthAccount = CloudAuthAccount(
    uid = uid,
    email = email,
    displayName = displayName,
  )

  companion object {
    private const val TAG = "MoodFlowAuth"
  }
}
