package com.kmhmubin.kothagolp.ui.screens.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Per-novel find → replace rules (#13). Saved rules apply to every chapter of this novel. */
@Composable
fun FindReplaceDialog(
    initial: List<Pair<String, String>>,
    onSave: (List<Pair<String, String>>) -> Unit,
    onDismiss: () -> Unit
) {
    val rules = remember { mutableStateListOf<Pair<String, String>>().apply { addAll(initial) } }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Find & replace") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Applies to every chapter of this novel. Matches exact text, case-sensitive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = find, onValueChange = { find = it },
                    label = { Text("Find") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = replace, onValueChange = { replace = it },
                    label = { Text("Replace with") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        rules.removeAll { it.first == find }
                        rules.add(find to replace)
                        find = ""; replace = ""
                    },
                    enabled = find.isNotEmpty(),
                    modifier = Modifier.align(Alignment.End)
                ) { Text("Add rule") }

                LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                    itemsIndexed(rules) { index, (f, r) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "$f → ${r.ifEmpty { "(remove)" }}",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            IconButton(onClick = { rules.removeAt(index) }) {
                                Icon(Icons.Default.Close, contentDescription = "Delete rule $f")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // A typed-but-not-added pair still counts, so "type → Save" works.
                if (find.isNotEmpty()) { rules.removeAll { it.first == find }; rules.add(find to replace) }
                onSave(rules.toList())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
