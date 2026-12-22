package sh.ory.oryclientexample

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientApi
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceEnrollment
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OryLoginFlowOptions
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.auth.AccountCreatedScreen
import sh.ory.oryclientexample.auth.WelcomeScreen
import sh.ory.oryclientexample.device.DeviceLoginScreen
import sh.ory.oryclientexample.device.DeviceLoginViewModel
import sh.ory.oryclientexample.device.DeviceScreen
import sh.ory.oryclientexample.device.DeviceStepUpSection
import sh.ory.oryclientexample.device.DeviceStepUpViewModel
import sh.ory.oryclientexample.device.DeviceViewModel
import sh.ory.oryclientexample.login.LoginScreen
import sh.ory.oryclientexample.login.LoginViewModel
import sh.ory.oryclientexample.recovery.RecoveryScreen
import sh.ory.oryclientexample.recovery.RecoveryViewModel
import sh.ory.oryclientexample.registration.RegistrationScreen
import sh.ory.oryclientexample.registration.RegistrationViewModel
import sh.ory.oryclientexample.settings.SettingsScreen
import sh.ory.oryclientexample.settings.SettingsViewModel
import sh.ory.oryclientexample.ui.SignedInScreen
import sh.ory.oryclientexample.verification.VerificationScreen
import sh.ory.oryclientexample.verification.VerificationViewModel

/**
 * The example's screens. They are serializable, so the back stack survives a
 * configuration change and process death; a screen keeps only ids, such as a
 * flow id, and its view model fetches the flow again.
 */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Loading : Screen

    @Serializable data object Welcome : Screen

    @Serializable data object Login : Screen

    /** Passwordless sign-in with this device's key: its PIN when [withPin], biometrics otherwise. */
    @Serializable data class DeviceLogin(val withPin: Boolean) : Screen

    @Serializable data object Registration : Screen

    /** [signedIn] is `true` when the user is already signed in and the app opens after verification. */
    @Serializable data class Verification(val flowId: String, val address: String, val signedIn: Boolean = false) : Screen

    @Serializable data object AccountCreated : Screen

    @Serializable data object Recovery : Screen

    @Serializable data object SecondFactor : Screen

    @Serializable data object Home : Screen

    @Serializable data object Settings : Screen

    /** Setting this device up as a second factor, and verifying with it. */
    @Serializable data object Device : Screen
}

/**
 * The app's navigation, with Navigation 3: one back stack of [Screen]s, each
 * with its own view models that live as long as the screen is on the stack.
 *
 * [AppViewModel] decides which journey the user is in: signed out, finishing a
 * second factor, or signed in. When that changes, the back stack is replaced by
 * the journey's first screen; within a journey, screens push and pop.
 */
@Composable
fun OryClientExampleApp(
    client: OryClientApi,
    modifier: Modifier = Modifier,
) {
    val appViewModel: AppViewModel = viewModel(
        factory = viewModelFactory { initializer { AppViewModel(client) } },
    )
    val appState by appViewModel.state.collectAsStateWithLifecycle()
    val isRefreshing by appViewModel.isRefreshing.collectAsStateWithLifecycle()
    val backStack = rememberNavBackStack(Screen.Loading)

    LaunchedEffect(appState) {
        journeyStart(appState, backStack.toList())?.let(backStack::replaceAll)
    }

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<Screen.Loading> { Spinner(modifier) }

            entry<Screen.Welcome> {
                val scope = rememberCoroutineScope()
                WelcomeScreen(
                    onSignIn = { scope.launch { backStack.add(signInScreen(client)) } },
                    onCreateAccount = { backStack.add(Screen.Registration) },
                    modifier = modifier,
                )
            }

            entry<Screen.Login> {
                val loginViewModel: LoginViewModel = viewModel(
                    factory = viewModelFactory { initializer { LoginViewModel(client, appViewModel::onSignedIn) } },
                )
                LoginScreen(
                    loginViewModel,
                    modifier = modifier,
                    onForgotPassword = { backStack.add(Screen.Recovery) },
                    onVerificationNeeded = { handle -> backStack.add(Screen.Verification(handle.flowId, handle.address)) },
                )
            }

            entry<Screen.DeviceLogin> { screen ->
                val deviceLoginViewModel: DeviceLoginViewModel = viewModel(
                    factory = viewModelFactory { initializer { DeviceLoginViewModel(client, appViewModel::onSignedIn) } },
                )
                DeviceLoginScreen(
                    viewModel = deviceLoginViewModel,
                    withPin = screen.withPin,
                    onUsePassword = {
                        backStack.removeLastOrNull()
                        backStack.add(Screen.Login)
                    },
                    modifier = modifier,
                )
            }

            entry<Screen.Registration> {
                val registrationViewModel: RegistrationViewModel = viewModel(
                    factory = viewModelFactory { initializer { RegistrationViewModel(client, appViewModel::onSignedIn) } },
                )
                RegistrationScreen(
                    viewModel = registrationViewModel,
                    onVerificationNeeded = { handle: OryVerificationHandle, signedIn: Boolean ->
                        backStack.add(Screen.Verification(handle.flowId, handle.address, signedIn))
                    },
                    onAccountCreated = { backStack.add(Screen.AccountCreated) },
                    modifier = modifier,
                )
            }

            entry<Screen.Verification> { screen ->
                val verificationViewModel: VerificationViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { VerificationViewModel(client, existingFlowId = screen.flowId) }
                    },
                )
                // A user who registered with a session enters the app after verification; the
                // stored session is read again. Everyone else signs in.
                val enterApp: () -> Unit = {
                    backStack.replaceAll(Screen.Home)
                    appViewModel.evaluateSession()
                }
                val signIn: () -> Unit = { backStack.add(Screen.Login) }
                VerificationScreen(
                    viewModel = verificationViewModel,
                    onVerified = if (screen.signedIn) enterApp else signIn,
                    modifier = modifier,
                    onSkip = enterApp.takeIf { screen.signedIn },
                    successMessage = if (screen.signedIn) "Your address has been verified." else "Your address has been verified. Sign in to finish.",
                    continueLabel = if (screen.signedIn) "Continue" else "Continue to sign in",
                )
            }

            entry<Screen.AccountCreated> {
                AccountCreatedScreen(onSignIn = { backStack.add(Screen.Login) }, modifier = modifier)
            }

            entry<Screen.Recovery> {
                val recoveryViewModel: RecoveryViewModel = viewModel(
                    factory = viewModelFactory { initializer { RecoveryViewModel(client, appViewModel::evaluateSession) } },
                )
                RecoveryScreen(
                    viewModel = recoveryViewModel,
                    setNewPassword = { handle ->
                        val settingsViewModel: SettingsViewModel = viewModel(
                            key = "recovery-settings-${handle.flowId}",
                            factory = viewModelFactory {
                                initializer {
                                    SettingsViewModel(
                                        client = client,
                                        existingFlowId = handle.flowId,
                                        onPasswordChanged = recoveryViewModel::passwordChanged,
                                    )
                                }
                            },
                        )
                        SettingsScreen(
                            settingsViewModel,
                            verificationClient = client,
                            loginClient = client,
                            title = "Set a new password",
                            preferredMethod = OryNodeGroup.Password,
                        )
                    },
                    modifier = modifier,
                )
            }

            entry<Screen.SecondFactor> {
                val secondFactorViewModel: LoginViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            LoginViewModel(
                                client = client,
                                onSignedIn = appViewModel::onSecondFactorCompleted,
                                options = OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 },
                            )
                        }
                    },
                )
                val deviceStepUpViewModel: DeviceStepUpViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { DeviceStepUpViewModel(client, appViewModel::onSecondFactorCompleted) }
                    },
                )
                LoginScreen(
                    viewModel = secondFactorViewModel,
                    modifier = modifier,
                    onCancel = appViewModel::signOut,
                    cancelLabel = "Sign out",
                    aboveForm = { DeviceStepUpSection(deviceStepUpViewModel) },
                )
            }

            entry<Screen.Home> {
                val session = (appState as? AppUiState.SignedIn)?.session
                if (session == null) {
                    Spinner(modifier)
                } else {
                    SignedInScreen(
                        session = session,
                        isRefreshing = isRefreshing,
                        onRefresh = appViewModel::refresh,
                        onOpenSettings = { backStack.add(Screen.Settings) },
                        onOpenDevice = { backStack.add(Screen.Device) },
                        onSignOut = appViewModel::signOut,
                        modifier = modifier,
                    )
                }
            }

            entry<Screen.Settings> {
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = viewModelFactory { initializer { SettingsViewModel(client) } },
                )
                SettingsScreen(
                    viewModel = settingsViewModel,
                    verificationClient = client,
                    loginClient = client,
                    onClose = {
                        backStack.removeLastOrNull()
                        appViewModel.refresh()
                    },
                    modifier = modifier,
                )
            }

            entry<Screen.Device> {
                val session = (appState as? AppUiState.SignedIn)?.session
                if (session == null) {
                    Spinner(modifier)
                } else {
                    val context = LocalContext.current
                    val deviceViewModel: DeviceViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer {
                                DeviceViewModel(
                                    client = client,
                                    session = session,
                                    deviceName = deviceName(context),
                                    onSessionChanged = appViewModel::onSecondFactorCompleted,
                                )
                            }
                        },
                    )
                    DeviceScreen(
                        viewModel = deviceViewModel,
                        onClose = { backStack.removeLastOrNull() },
                        modifier = modifier,
                    )
                }
            }
        },
    )
}

/**
 * The screen "Sign in" opens: PIN or biometric sign-in when this device holds a key with a PIN or
 * biometrics, as the iOS example does, and the login flow otherwise. `deviceEnrollment()` reads
 * local state only.
 */
internal suspend fun signInScreen(client: OryDeviceEnrollment): Screen {
    val enrollment = try {
        client.deviceEnrollment()
    } catch (_: OryClientException) {
        return Screen.Login
    }
    return when (enrollment) {
        OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin) -> Screen.DeviceLogin(withPin = true)
        OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform) -> Screen.DeviceLogin(withPin = false)
        else -> Screen.Login
    }
}

/** The name the user gave this device in system settings, or its model. Ory lists the key under it. */
private fun deviceName(context: Context): String =
    Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

/**
 * The first screen of [state]'s journey, or `null` to keep [stack]: a configuration change or
 * process death restores a stack that already starts with the journey's screen. A verification
 * that a registration started for a signed-in user also stays, until the user finishes or skips
 * it; leaving it opens the app explicitly.
 */
internal fun journeyStart(state: AppUiState, stack: List<NavKey>): Screen? {
    val first = when (state) {
        is AppUiState.Loading -> return null
        is AppUiState.SignedOut -> Screen.Welcome
        is AppUiState.NeedsSecondFactor -> Screen.SecondFactor
        is AppUiState.SignedIn -> Screen.Home
    }
    if (stack.firstOrNull() == first) return null
    val pendingVerification = stack.lastOrNull() as? Screen.Verification
    if (state is AppUiState.SignedIn && pendingVerification?.signedIn == true) return null
    return first
}

/** Replaces the whole stack with [first], without leaving it empty in between. */
private fun NavBackStack<NavKey>.replaceAll(first: Screen) {
    add(first)
    while (size > 1) removeAt(0)
}

@Composable
private fun Spinner(modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
    }
}
