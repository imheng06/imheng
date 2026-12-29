package com.imheng.screencoach

import android.content.Context

/** What went wrong, in the user's language. */
fun LookResult.Failed.message(context: Context): String = when (reason) {
    Failure.KEY -> context.getString(R.string.err_key)
    Failure.CREDIT -> context.getString(R.string.err_credit)
    Failure.LIMIT, Failure.BUSY -> context.getString(R.string.err_busy)
    Failure.NETWORK -> context.getString(R.string.err_network)
    Failure.REFUSED -> context.getString(R.string.err_refused)
    Failure.OTHER -> context.getString(R.string.err_other, detail)
}
