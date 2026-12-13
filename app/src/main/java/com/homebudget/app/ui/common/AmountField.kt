package com.homebudget.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.homebudget.app.domain.money.AmountExpression
import com.homebudget.app.domain.money.ExpressionResult

/** Friendly text for a sum that cannot be used; null when it is fine (or empty). */
fun amountWarning(result: ExpressionResult, maxFractionDigits: Int): String? = when (result) {
    is ExpressionResult.Valid, ExpressionResult.Empty -> null
    ExpressionResult.Unfinished -> "Finish the sum, for example 150+50"
    is ExpressionResult.UnknownCharacter -> "Use only numbers and + − × ÷ ( )"
    ExpressionResult.BracketsDontMatch -> "Brackets don't match"
    ExpressionResult.DivisionByZero -> "Can't divide by zero"
    ExpressionResult.TooLarge -> "Amount is too large"
    ExpressionResult.NotPositive -> "Amount must be more than zero"
    ExpressionResult.TooManyDecimals ->
        if (maxFractionDigits <= 0) "Use whole numbers only" else "Use at most $maxFractionDigits decimal places"
}

/** "= ₹350.00" under a typed sum; null for plain numbers and anything that is not a valid sum. */
fun amountPreview(result: ExpressionResult, format: (Long) -> String): String? =
    if (result is ExpressionResult.Valid && result.wasExpression) {
        "= " + format(result.minor) + if (result.rounded) " · rounded" else ""
    } else {
        null
    }

/**
 * True when the keyboard went away while the amount field still has focus. The field then gives up
 * focus, so the operator row (shown only while the field is focused) goes with the keyboard.
 */
internal fun shouldClearFocusWhenKeyboardHides(keyboardWasShown: Boolean, keyboardShown: Boolean, focused: Boolean): Boolean =
    focused && keyboardWasShown && !keyboardShown

/** What an [AmountField] offers the shared operator row while it has focus. */
internal interface AmountKeyTarget {
    fun insert(text: String)
    fun delete()
}

/**
 * Connects the amount fields of one screen to one [AmountOperatorRow]. Create it once per screen
 * with [rememberAmountInputController], pass it to every [AmountField] and to the row.
 */
@Stable
class AmountInputController {
    private var target: AmountKeyTarget? = null

    /** True while an amount field of this screen has focus. */
    var active by mutableStateOf(false)
        private set

    internal fun attach(t: AmountKeyTarget) {
        target = t
        active = true
    }

    internal fun detach(t: AmountKeyTarget) {
        if (target === t) {
            target = null
            active = false
        }
    }

    fun insert(text: String) { target?.insert(text) }
    fun delete() { target?.delete() }
}

@Composable
fun rememberAmountInputController(): AmountInputController = remember { AmountInputController() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
    label: String,
    prefix: String,
    error: String?,
    preview: String?,
    decimalKeyboard: Boolean,
    controller: AmountInputController,
    modifier: Modifier = Modifier,
    testTag: String = "amount",
    imeAction: ImeAction = ImeAction.Done,
    readOnly: Boolean = false,
    /** Helper text shown under the field while there is no error. */
    supporting: String? = null,
    /** Called when the field gets focus (a line shows its typed `5*30` again). */
    onFocus: () -> Unit = {},
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    var hadFocus by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var keyboardWasShown by remember { mutableStateOf(false) }
    val keyboardShown = WindowInsets.isImeVisible
    val focusManager = LocalFocusManager.current
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val currentOnFocus by rememberUpdatedState(onFocus)
    val currentReadOnly by rememberUpdatedState(readOnly)

    val target = remember {
        object : AmountKeyTarget {
            override fun insert(text: String) {
                if (currentReadOnly) return
                val sel = field.selection
                val newText = field.text.replaceRange(sel.min, sel.max, text)
                if (newText.length > AmountExpression.MAX_LENGTH) return
                field = TextFieldValue(newText, TextRange(sel.min + text.length))
                currentOnChange(newText)
            }

            override fun delete() {
                if (currentReadOnly) return
                val sel = field.selection
                val from: Int
                val to: Int
                if (!sel.collapsed) {
                    from = sel.min; to = sel.max
                } else if (sel.min > 0) {
                    from = sel.min - 1; to = sel.min
                } else {
                    return
                }
                val newText = field.text.removeRange(from, to)
                field = TextFieldValue(newText, TextRange(from))
                currentOnChange(newText)
            }
        }
    }

    LaunchedEffect(keyboardShown, focused) {
        if (shouldClearFocusWhenKeyboardHides(keyboardWasShown, keyboardShown, focused)) {
            keyboardWasShown = false
            focusManager.clearFocus()
        } else if (keyboardShown && focused) {
            keyboardWasShown = true
        } else if (!focused) {
            keyboardWasShown = false
        }
    }

    OutlinedTextField(
        value = field,
        onValueChange = { new ->
            if (new.text.length > AmountExpression.MAX_LENGTH) return@OutlinedTextField
            val changed = new.text != field.text
            field = new
            if (changed) currentOnChange(new.text)
        },
        label = { Text(label) },
        prefix = { Text(prefix) },
        isError = error != null,
        // The "= 350.00" result sits inside the field, so the field never changes height while typing.
        trailingIcon = preview?.let { { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp)) } },
        supportingText = (error ?: supporting)?.let { { Text(it) } },
        readOnly = readOnly,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimalKeyboard) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = { currentOnCommit(); focusManager.clearFocus() },
            onNext = { currentOnCommit(); focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) },
        ),
        singleLine = true,
        textStyle = MaterialTheme.typography.headlineSmall,
        modifier = modifier
            .onFocusChanged { f ->
                focused = f.isFocused
                if (f.isFocused) {
                    hadFocus = true
                    // A read-only field gets no operator row: + - x / would change its text.
                    if (!currentReadOnly) controller.attach(target)
                    currentOnFocus()
                } else {
                    controller.detach(target)
                    if (hadFocus) {
                        hadFocus = false
                        currentOnCommit()
                    }
                }
            }
            .testTag(testTag),
    )
}

private data class OperatorKey(val symbol: String, val description: String)

private val operatorKeys = listOf(
    OperatorKey("+", "plus"),
    OperatorKey("−", "minus"),
    OperatorKey("×", "multiply"),
    OperatorKey("÷", "divide"),
    OperatorKey("(", "open bracket"),
    OperatorKey(")", "close bracket"),
)

/**
 * Keys + − × ÷ ( ) and delete. Shown only while an amount field of [controller] has focus.
 * Place it at the bottom of the screen's content, above the keyboard (see the transaction form).
 */
@Composable
fun AmountOperatorRow(controller: AmountInputController, modifier: Modifier = Modifier) {
    if (!controller.active) return
    Surface(modifier.fillMaxWidth(), tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            operatorKeys.forEach { key ->
                OperatorButton(key.symbol, key.description, Modifier.weight(1f)) { controller.insert(key.symbol) }
            }
            OperatorButton("⌫", "delete", Modifier.weight(1f)) { controller.delete() }
        }
    }
}

@Composable
private fun OperatorButton(symbol: String, description: String, modifier: Modifier, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
    ) {
        Text(symbol, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics { })
    }
}
