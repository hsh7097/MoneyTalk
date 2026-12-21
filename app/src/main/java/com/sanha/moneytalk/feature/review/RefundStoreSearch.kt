package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R

@Composable
internal fun RefundStoreSearch(store: String, onChange: (String) -> Unit, onFind: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReviewHint(stringResource(R.string.review_missing_store))
        OutlinedTextField(
            value = store,
            onValueChange = onChange,
            label = { Text(stringResource(R.string.review_store_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            onClick = { onFind(store.trim()) },
            enabled = store.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.review_find_store)) }
    }
}
