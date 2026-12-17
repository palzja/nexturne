package com.nocturne.music.feature.account.nocturne

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nocturne.music.MainActivity

/**
 * The end of the Google sign-in in the browser: `nocturne://auth/done?code=..&state=..` (AKUN-NOCTURNE.md section 2).
 * Shows nothing: the link goes to [NocturneLogin] (which checks the state before anything is sent), and the app's
 * screen comes back to the front, which closes the Custom Tab above it.
 */
class AuthDoneActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) NocturneLogin.onRedirect(applicationContext, intent?.dataString)
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        finish()
    }
}
