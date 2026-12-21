package com.pulseline.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pulseline.data.Export
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Download" saves the export zip to the phone's Downloads folder; "Share" opens the share sheet. */
@Composable
fun ExportButtons(vm: MainViewModel, state: UiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }

    fun run(label: String, action: suspend (java.io.File) -> Unit) {
        working = label
        scope.launch {
            try {
                action(vm.buildExport())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.showMessage("Export failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                working = null
            }
        }
    }

    val enabled = working == null && state.loaded
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            enabled = enabled,
            onClick = {
                run("download") { file ->
                    val where = withContext(Dispatchers.IO) { Export.saveToDownloads(context, file) }
                    vm.showMessage("Saved to $where")
                }
            },
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (working == "download") "Saving…" else "Download")
        }
        OutlinedButton(enabled = enabled, onClick = { run("share") { file -> Export.share(context, file) } }) {
            Icon(Icons.Rounded.IosShare, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (working == "share") "Preparing…" else "Share")
        }
    }
}
