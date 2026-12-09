package io.github.magisk317.relay.auth

import android.app.Activity

class NoOpGoogleSignInHelper : GoogleSignInHelper {
    override suspend fun signIn(activity: Activity): Nothing =
        throw UnsupportedOperationException("Google sign-in is not available")

    override suspend fun signOut() = Unit
}
