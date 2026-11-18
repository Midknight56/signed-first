package com.midknightltd.signedfirst.ui

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.midknightltd.signedfirst.logic.Shared
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The trade ids from shared/rules/trades.json, in its order. The schemas allow these and no others. */
val TRADE_IDS: List<String> by lazy {
    kotlinx.serialization.json.Json.parseToJsonElement(Shared.text("rules/trades.json")).jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
}

/** The shared words for a trade ("hvac" reads "Heating and cooling"). */
fun tradeWord(id: String?): String = id?.let { S("trade.$it") }.orEmpty()

/** Every trade as a chip that wraps to the next row on a small phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TradePicker(selected: String?, onPick: (String) -> Unit, modifier: Modifier = Modifier, only: List<String> = TRADE_IDS) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.gap),
        verticalArrangement = Arrangement.spacedBy(Tokens.gap),
    ) {
        only.forEach { t ->
            val on = t == selected
            Box(
                Modifier
                    .testTag("trade:$t")
                    .heightIn(min = Tokens.touch)
                    .background(if (on) Tokens.copyWash else Tokens.sheet, RoundedCornerShape(Tokens.corner))
                    .border(Tokens.outline, if (on) Tokens.copy else Tokens.rule, RoundedCornerShape(Tokens.corner))
                    .selectable(selected = on, role = Role.RadioButton) { onPick(t) }
                    .padding(horizontal = Tokens.edge, vertical = Tokens.pad),
                contentAlignment = Alignment.Center,
            ) { Text(tradeWord(t), style = Type.label) }
        }
    }
}
