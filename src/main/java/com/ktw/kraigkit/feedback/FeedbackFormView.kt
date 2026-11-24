package com.ktw.kraigkit.feedback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ktw.kraigkit.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** iOS `FeedbackFormLayout` (KraigKit 0.2.8, #79): the same framing in every app (pt). */
object FeedbackFormLayout {
    const val horizontalPadding = 24.0
    const val verticalPadding = 16.0
    const val spacing = 12.0
    const val messageFloor = 96.0
    const val messageCorner = 8.0
    const val messageInnerPadding = 8.0
    const val title = 28.0
    const val body = 17.0
    const val status = 15.0
    const val errorCode = 11.0
    const val checkmarkSize = 64.0
    const val confirmationSpacing = 16.0
    const val confirmationText = 22.0
}

/** iOS `FeedbackFormStyle`: the host's colors (no layout; the kit owns that). */
data class FeedbackFormStyle(
    val tint: Color = Color(0xFF0A84FF),
    val background: Color = Color.Black,
    val foreground: Color = Color.White,
    val secondary: Color = Color.Gray,
    val sendFontWeight: FontWeight = FontWeight.SemiBold,
    val messageBackground: Color = Color(0xFF1C1C1E),
    val messageBorderColor: Color = Color.Gray.copy(alpha = 0.4f),
    val messageBorderWidth: Double = 1.0,
)

object FeedbackAccessibility {
    const val MESSAGE_TAG = "kraigkit.feedback.message"
    const val SEND_TAG = "kraigkit.feedback.send"
}

/**
 * iOS `FeedbackFormView`: the title with **Send** top-right (no Done, no Cancel; the host's sheet
 * gives the grab bar and swipe to close), the prompt, the message box filling the sheet down to
 * the navigation bar or the keyboard (at least 96 pt), the status line and, after a failed send,
 * the "Error code:" line. After a send the checkmark and [FeedbackSentConfirmation] show for 1.75 s,
 * then [onDismiss]. No mail fallback.
 */
@Composable
fun FeedbackFormView(
    sender: FeedbackSender,
    title: String,
    messagePrompt: String,
    sendTitle: String,
    statusText: (FeedbackFormStatus) -> String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    style: FeedbackFormStyle = FeedbackFormStyle(),
    sentConfirmation: FeedbackSentConfirmation? = FeedbackSentConfirmation.standard,
    errorCodeLine: @Composable (FeedbackFailureDetail) -> String = { stringResource(R.string.kraigkit_feedback_error_code, it.codeLine) },
    onSent: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val status = sender.status
    val confirmationMessage = sentConfirmation?.message ?: stringResource(R.string.kraigkit_feedback_sent)
    val dismiss by rememberUpdatedState(onDismiss)
    val sent by rememberUpdatedState(onSent)
    LaunchedEffect(status) {
        if (status != FeedbackFormStatus.Sent) return@LaunchedEffect
        val confirmation = sentConfirmation
        if (confirmation == null) {
            sent()
            return@LaunchedEffect
        }
        FeedbackSentDismissal.perform(
            message = confirmationMessage,
            durationSeconds = confirmation.durationSeconds,
            sleep = { delay((it * 1000).toLong()) },
            announce = {}, // the confirmation is a polite live region
            onSent = { sent() },
            dismiss = { dismiss() },
        )
    }
    Box(modifier.fillMaxSize().background(style.background)) {
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = FeedbackFormLayout.horizontalPadding.dp, vertical = FeedbackFormLayout.verticalPadding.dp),
            verticalArrangement = Arrangement.spacedBy(FeedbackFormLayout.spacing.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    title,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = TextStyle(color = style.foreground, fontSize = FeedbackFormLayout.title.sp, fontWeight = FontWeight.Bold),
                )
                val enabled = FeedbackSender.sendIsEnabled(status, sentConfirmation)
                BasicText(
                    sendTitle,
                    modifier = Modifier
                        .semantics { testTag = FeedbackAccessibility.SEND_TAG }
                        .clickable(enabled = enabled, role = Role.Button) { scope.launch { sender.submit() } }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    style = TextStyle(
                        color = if (enabled) style.tint else style.secondary,
                        fontSize = FeedbackFormLayout.body.sp,
                        fontWeight = style.sendFontWeight,
                    ),
                )
            }
            BasicText(messagePrompt, style = TextStyle(color = style.foreground, fontSize = FeedbackFormLayout.body.sp))
            val shape = RoundedCornerShape(FeedbackFormLayout.messageCorner.dp)
            BasicTextField(
                value = sender.draft,
                onValueChange = sender::updateDraft,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = true)
                    .heightIn(min = FeedbackFormLayout.messageFloor.dp)
                    .background(style.messageBackground, shape)
                    .border(style.messageBorderWidth.dp, style.messageBorderColor, shape)
                    .padding(FeedbackFormLayout.messageInnerPadding.dp)
                    .semantics {
                        testTag = FeedbackAccessibility.MESSAGE_TAG
                        contentDescription = messagePrompt
                    },
                textStyle = TextStyle(color = style.foreground, fontSize = FeedbackFormLayout.body.sp),
                cursorBrush = SolidColor(style.tint),
            )
            val line = statusText(status)
            if (line.isNotEmpty()) {
                BasicText(
                    line,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = TextStyle(color = style.secondary, fontSize = FeedbackFormLayout.status.sp),
                )
            }
            val detail = sender.failureDetail
            if (detail != null && FeedbackSender.showsErrorCode(status)) {
                SelectionContainer {
                    BasicText(
                        errorCodeLine(detail),
                        style = TextStyle(color = style.secondary, fontSize = FeedbackFormLayout.errorCode.sp, fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
        if (FeedbackSender.showsSentConfirmation(status, sentConfirmation)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(style.background)
                    .clickable(enabled = false) {}
                    .padding(24.dp)
                    .semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = confirmationMessage
                    },
                verticalArrangement = Arrangement.spacedBy(FeedbackFormLayout.confirmationSpacing.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Checkmark(style.tint, style.background)
                BasicText(
                    confirmationMessage,
                    style = TextStyle(
                        color = style.foreground,
                        fontSize = FeedbackFormLayout.confirmationText.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
}

/** iOS `checkmark.circle.fill`: a filled circle with the check cut in the background color. */
@Composable
private fun Checkmark(tint: Color, cut: Color) {
    Canvas(Modifier.size(FeedbackFormLayout.checkmarkSize.dp)) {
        val r = size.minDimension / 2
        drawCircle(tint, radius = r)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.28f, h * 0.52f)
            lineTo(w * 0.44f, h * 0.67f)
            lineTo(w * 0.73f, h * 0.36f)
        }
        drawPath(path, cut, style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
