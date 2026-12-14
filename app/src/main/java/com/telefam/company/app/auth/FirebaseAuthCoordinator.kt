package com.telefam.company.app.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.auth.auth
import com.telefam.company.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface FirebasePhoneStartOutcome {
    data class CodeSent(
        val verificationId: String,
        val resendToken: PhoneAuthProvider.ForceResendingToken?
    ) : FirebasePhoneStartOutcome

    data class AutoVerified(val credential: PhoneAuthCredential) : FirebasePhoneStartOutcome
    data object RateLimited : FirebasePhoneStartOutcome
    data object NoInternet : FirebasePhoneStartOutcome
    data object Failed : FirebasePhoneStartOutcome
}

sealed interface FirebaseTokenOutcome {
    data class Success(val idToken: String) : FirebaseTokenOutcome
    data object NoInternet : FirebaseTokenOutcome
    data object Failed : FirebaseTokenOutcome
}

sealed interface GoogleFirebaseSignInOutcome {
    data class Success(val firebaseIdToken: String) : GoogleFirebaseSignInOutcome
    data object Cancelled : GoogleFirebaseSignInOutcome
    data object NoInternet : GoogleFirebaseSignInOutcome
    data object Failed : GoogleFirebaseSignInOutcome
}

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { error ->
        if (cont.isActive) cont.resumeWithException(error)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}

class FirebaseAuthCoordinator(private val appContext: Context) {

    private fun resolveAuth(): FirebaseAuth {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        return Firebase.auth
    }

    suspend fun signInWithGoogle(context: Context, nonce: String): GoogleFirebaseSignInOutcome {
        val webClientId = runCatching { context.getString(R.string.default_web_client_id) }.getOrNull().orEmpty()
        if (webClientId.isBlank()) {
            Log.e(TAG, "default_web_client_id resource missing; run ProvisionFirebase")
            return GoogleFirebaseSignInOutcome.Failed
        }

        val activity = context.findActivity() ?: context
        val googleIdToken: String = try {
            val credentialManager = CredentialManager.create(context)
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId)
                .setNonce(nonce)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()
            val result = credentialManager.getCredential(request = request, context = activity)
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                GoogleIdTokenCredential.createFrom(credential.data).idToken
            } else {
                return GoogleFirebaseSignInOutcome.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google sign-in cancelled by user or play-services configuration", e)
            return GoogleFirebaseSignInOutcome.Cancelled
        } catch (e: GetCredentialException) {
            Log.w(TAG, "Credential Manager sign-in failed", e)
            return GoogleFirebaseSignInOutcome.Failed
        }

        return try {
            val auth = resolveAuth()
            val authResult = auth.signInWithCredential(
                GoogleAuthProvider.getCredential(googleIdToken, null)
            ).awaitTask()
            val token = authResult.user?.getIdToken(true)?.awaitTask()?.token
            if (token.isNullOrBlank()) {
                GoogleFirebaseSignInOutcome.Failed
            } else {
                GoogleFirebaseSignInOutcome.Success(token)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            GoogleFirebaseSignInOutcome.NoInternet
        } catch (e: Exception) {
            Log.w(TAG, "Firebase Google signInWithCredential failed", e)
            GoogleFirebaseSignInOutcome.Failed
        }
    }

    suspend fun startPhoneNumberVerification(
        activity: Activity,
        e164Phone: String,
        resendToken: PhoneAuthProvider.ForceResendingToken? = null
    ): FirebasePhoneStartOutcome = suspendCancellableCoroutine { cont ->
        val auth = runCatching { resolveAuth() }.getOrElse {
            if (cont.isActive) cont.resume(FirebasePhoneStartOutcome.Failed)
            return@suspendCancellableCoroutine
        }

        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                if (cont.isActive) {
                    cont.resume(FirebasePhoneStartOutcome.AutoVerified(credential))
                }
            }

            override fun onVerificationFailed(e: FirebaseException) {
                Log.w(TAG, "Firebase phone verification failed", e)
                if (!cont.isActive) return
                val outcome = when (e) {
                    is FirebaseTooManyRequestsException -> FirebasePhoneStartOutcome.RateLimited
                    is FirebaseNetworkException -> FirebasePhoneStartOutcome.NoInternet
                    else -> FirebasePhoneStartOutcome.Failed
                }
                cont.resume(outcome)
            }

            override fun onCodeSent(
                verificationId: String,
                token: PhoneAuthProvider.ForceResendingToken
            ) {
                if (cont.isActive) {
                    cont.resume(FirebasePhoneStartOutcome.CodeSent(verificationId, token))
                }
            }
        }

        val optionsBuilder = PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(e164Phone)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)
        if (resendToken != null) {
            optionsBuilder.setForceResendingToken(resendToken)
        }
        PhoneAuthProvider.verifyPhoneNumber(optionsBuilder.build())
    }

    suspend fun signInWithPhoneCode(verificationId: String, smsCode: String): FirebaseTokenOutcome =
        signInWithPhoneCredential(PhoneAuthProvider.getCredential(verificationId, smsCode))

    suspend fun signInWithPhoneCredential(credential: PhoneAuthCredential): FirebaseTokenOutcome {
        return try {
            val auth = resolveAuth()
            val result = auth.signInWithCredential(credential).awaitTask()
            val token = result.user?.getIdToken(true)?.awaitTask()?.token
            if (token.isNullOrBlank()) FirebaseTokenOutcome.Failed else FirebaseTokenOutcome.Success(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            FirebaseTokenOutcome.NoInternet
        } catch (e: Exception) {
            Log.w(TAG, "Firebase phone credential sign-in failed", e)
            FirebaseTokenOutcome.Failed
        }
    }

    suspend fun linkPhoneCodeToCurrentUser(verificationId: String, smsCode: String): FirebaseTokenOutcome =
        linkPhoneCredentialToCurrentUser(PhoneAuthProvider.getCredential(verificationId, smsCode))

    suspend fun linkPhoneCredentialToCurrentUser(credential: PhoneAuthCredential): FirebaseTokenOutcome {
        return try {
            val auth = resolveAuth()
            val currentUser = auth.currentUser
                ?: return signInWithPhoneCredential(credential)

            if (currentUser.phoneNumber.isNullOrBlank()) {
                try {
                    currentUser.linkWithCredential(credential).awaitTask()
                } catch (collision: FirebaseAuthUserCollisionException) {
                    Log.w(TAG, "Phone already belongs to another Firebase UID", collision)
                    return FirebaseTokenOutcome.Failed
                }
            } else {
                currentUser.updatePhoneNumber(credential).awaitTask()
            }

            val token = currentUser.getIdToken(true).awaitTask().token
            if (token.isNullOrBlank()) FirebaseTokenOutcome.Failed else FirebaseTokenOutcome.Success(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: FirebaseNetworkException) {
            FirebaseTokenOutcome.NoInternet
        } catch (e: Exception) {
            Log.w(TAG, "Firebase phone linking failed", e)
            FirebaseTokenOutcome.Failed
        }
    }

    suspend fun signOutFirebaseAndCredentials() {
        withContext(NonCancellable) {
            runCatching {
                CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
            }
            runCatching {
                resolveAuth().signOut()
            }
        }
    }

    private companion object {
        const val TAG = "TelefamFirebaseAuth"
    }
}
