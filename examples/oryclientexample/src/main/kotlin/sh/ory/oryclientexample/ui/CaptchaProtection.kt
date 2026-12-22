package sh.ory.oryclientexample.ui

import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow

/**
 * Returns this flow, or throws when the project protects it with a captcha.
 *
 * `OryClient` cannot show a captcha, so Ory would reject every submit of such a
 * flow. The screen explains that instead of showing a form that cannot be sent.
 */
fun OryFlow.refusingCaptcha(): OryFlow =
    if (requiresCaptcha) throw OryClientException.CaptchaRequired() else this
