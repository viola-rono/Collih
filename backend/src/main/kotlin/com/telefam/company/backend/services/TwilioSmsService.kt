package com.telefam.company.backend.services

import com.telefam.company.backend.config.BackendConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.http.Parameters
import io.ktor.http.isSuccess

sealed interface SmsDispatchResult {
    data object Sent : SmsDispatchResult
    data object Failed : SmsDispatchResult
}

interface SmsDeliveryService {
    suspend fun sendOtp(phoneE164: String, code: String): SmsDispatchResult
}

class TwilioSmsService(
    private val config: BackendConfig,
    private val httpClient: HttpClient
) : SmsDeliveryService {
    override suspend fun sendOtp(phoneE164: String, code: String): SmsDispatchResult {
        if (config.twilioAccountSid.isBlank() ||
            config.twilioAuthToken.isBlank() ||
            config.twilioFromNumber.isBlank() ||
            config.twilioAccountSid.startsWith("AC_CHANGE_ME")
        ) {
            return SmsDispatchResult.Failed
        }

        return runCatching {
            val endpoint = "https://api.twilio.com/2010-04-01/Accounts/${config.twilioAccountSid}/Messages.json"
            val response = httpClient.submitForm(
                url = endpoint,
                formParameters = Parameters.build {
                    append("To", phoneE164)
                    append("From", config.twilioFromNumber)
                    append("Body", "Your Telefam verification code is $code. Valid for 5 minutes.")
                }
            ) {
                basicAuth(config.twilioAccountSid, config.twilioAuthToken)
            }
            if (response.status.isSuccess()) SmsDispatchResult.Sent else SmsDispatchResult.Failed
        }.getOrElse {
            SmsDispatchResult.Failed
        }
    }
}
