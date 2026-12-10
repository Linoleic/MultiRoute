package com.multiroute.util

import java.net.HttpURLConnection

internal object InternetProbePolicy {
    fun canUsePlatformValidation(platformValidated: Boolean, customProbeUrl: String?): Boolean =
        platformValidated && customProbeUrl.isNullOrBlank()

    fun isSuccessStatus(status: Int?): Boolean = status == HttpURLConnection.HTTP_NO_CONTENT
}
