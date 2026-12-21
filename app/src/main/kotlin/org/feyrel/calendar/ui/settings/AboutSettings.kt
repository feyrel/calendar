package org.feyrel.calendar.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.BuildConfig
import org.feyrel.calendar.R

@Composable
internal fun AboutSettings() {
    val uriHandler = LocalUriHandler.current
    val website = BuildConfig.PROJECT_WEBSITE_URL
    val repository = BuildConfig.PROJECT_REPOSITORY_URL
    val issues = repository.takeIf { it.isNotBlank() }?.let { "$it/issues" }.orEmpty()
    val donation = BuildConfig.PROJECT_DONATION_URL
    var linkError by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(title = stringResource(R.string.about_section_application)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.about_version_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.about_license),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.about_free_forever),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsSectionCard(title = stringResource(R.string.about_section_project_support)) {
            val openUrl: (String) -> Unit = { url ->
                linkError = try {
                    uriHandler.openUri(url)
                    false
                } catch (_: IllegalArgumentException) {
                    true
                }
            }
            listOfNotNull(
                if (website.isNotBlank()) stringResource(R.string.about_website) to website else null,
                stringResource(R.string.about_github) to repository,
                stringResource(R.string.about_issue_tracker) to issues,
            ).forEach { (label, url) ->
                OutlinedButton(
                    enabled = url.isNotBlank(),
                    onClick = { openUrl(url) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(label)
                }
            }
            Button(
                enabled = donation.isNotBlank(),
                onClick = { openUrl(donation) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(stringResource(R.string.about_donate), fontWeight = FontWeight.SemiBold)
            }
            if (linkError) Text(stringResource(R.string.about_link_error), color = MaterialTheme.colorScheme.error)
            if (repository.isBlank() || donation.isBlank()) {
                val status = when {
                    repository.isBlank() && donation.isBlank() -> stringResource(R.string.about_links_pending_both)
                    repository.isBlank() -> stringResource(R.string.about_links_pending_project)
                    else -> stringResource(R.string.about_links_pending_donation)
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
