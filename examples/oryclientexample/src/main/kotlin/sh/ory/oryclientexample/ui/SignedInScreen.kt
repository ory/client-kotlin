package sh.ory.oryclientexample.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import sh.ory.oryclient.OrySession

@Composable
fun SignedInScreen(
    session: OrySession,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevice: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Signed in", style = MaterialTheme.typography.headlineSmall)
        InfoRow("Session ID", session.id)
        InfoRow("Active", if (session.isActive) "Yes" else "No")
        InfoRow("Assurance", session.authenticatorAssuranceLevel.name)
        session.identity?.let { InfoRow("Identity ID", it.id) }
        session.expiresAt?.let { InfoRow("Expires", readable(it)) }

        OutlinedButton(onClick = onRefresh, enabled = !isRefreshing) {
            Text("Refresh session info")
            if (isRefreshing) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
        OutlinedButton(onClick = onOpenSettings) { Text("Account settings") }
        OutlinedButton(onClick = onOpenDevice) { Text("This device") }
        Button(onClick = onSignOut) { Text("Sign out") }
    }
}

private fun readable(instant: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(instant)

@Composable
private fun InfoRow(label: String, value: String) {
    Text("$label: $value")
}
