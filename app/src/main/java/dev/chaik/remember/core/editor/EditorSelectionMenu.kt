package dev.chaik.remember.core.editor

import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.chaik.remember.R

private val selectionTools = listOf(
    EditorTool.Bold to R.drawable.ic_editor_menu_bold,
    EditorTool.Italic to R.drawable.ic_editor_menu_italic,
    EditorTool.Strike to R.drawable.ic_editor_menu_strike,
    EditorTool.Underline to R.drawable.ic_editor_menu_underline,
    EditorTool.Spoiler to 0,
    EditorTool.Link to R.drawable.ic_editor_menu_link,
)

private data object ParagraphMenuItem

@Composable
internal fun Modifier.editorSelectionMenu(block: EditorState.TextBlock, state: EditorState): Modifier {
    val labels = selectionTools.map { (tool, _) -> stringResource(tool.label) }
    val paragraphLabel = stringResource(R.string.editor_paragraph)
    return appendTextContextMenuComponents {
        if (block.value.selection.collapsed) return@appendTextContextMenuComponents
        separator()
        selectionTools.forEachIndexed { index, (tool, icon) ->
            item(key = tool, label = labels[index], leadingIcon = icon) {
                tool.apply(state)
                close()
            }
        }
        item(key = ParagraphMenuItem, label = paragraphLabel, leadingIcon = R.drawable.ic_editor_menu_paragraph) {
            state.format(MarkdownFormatting::makeParagraph)
            close()
        }
    }
}
