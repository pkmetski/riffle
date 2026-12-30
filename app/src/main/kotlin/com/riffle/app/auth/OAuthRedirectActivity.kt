package com.riffle.app.auth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.riffle.app.MainActivity
import com.riffle.app.R
import com.riffle.core.sources.auth.BrowserRedirectInbox
import com.riffle.core.sources.auth.RedirectDelivery
import org.koin.android.ext.android.inject

/** Receives `riffle://oauth` from the browser, hands it to the waiting sign-in, and returns to Riffle. */
class OAuthRedirectActivity : Activity() {

    private val inbox: BrowserRedirectInbox by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val delivery = intent?.dataString?.let(inbox::deliver) ?: RedirectDelivery.Ignored
        if (delivery == RedirectDelivery.NoSignInWaiting) {
            Toast.makeText(this, R.string.error_browser_sign_in_expired, Toast.LENGTH_LONG).show()
        }
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
        )
        finish()
    }
}
