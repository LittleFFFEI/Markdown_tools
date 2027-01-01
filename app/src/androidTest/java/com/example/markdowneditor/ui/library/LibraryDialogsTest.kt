package com.example.markdowneditor.ui.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryDialogsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun renameSelectsOnlyTheStemAndChecksTheNameBeforeImeDone() {
        var result: String? = null
        composeRule.setContent {
            MaterialTheme {
                LibraryNameDialog(
                    title = "重命名", initialValue = "old.name.md", confirmLabel = "确定",
                    testTag = "rename", file = true, onConfirm = { result = it }, onDismiss = {},
                )
            }
        }
        val name = composeRule.onNodeWithTag("library_name_input")
        val confirm = composeRule.onNodeWithTag("library_name_confirm")
        name.assertIsFocused()
        confirm.assertIsNotEnabled()
        name.performTextInput("笔记")
        name.performImeAction()
        composeRule.runOnIdle { assertEquals("笔记.md", result) }
        name.performTextReplacement("bad/name.md")
        confirm.assertIsNotEnabled()
    }

    @Test
    fun deleteChoiceCanMoveAnItemToTrash() {
        val moved = AtomicBoolean(false)
        composeRule.setContent {
            MaterialTheme {
                DeleteChoiceDialog(
                    itemName = "notes.md",
                    onMoveToTrash = { moved.set(true) },
                    onRequestPermanentDelete = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("library_delete_choice_dialog").assertExists()
        composeRule.onNodeWithTag("library_move_to_trash").performClick()
        assertTrue(moved.get())
    }

    @Test
    fun permanentDeleteRequiresASecondConfirmation() {
        val deleted = AtomicBoolean(false)
        composeRule.setContent {
            var confirmationRequested by remember { mutableStateOf(false) }
            MaterialTheme {
                if (confirmationRequested) {
                    PermanentDeleteDialog(
                        itemName = "notes.md",
                        testTag = "library_permanent_delete_entry_dialog",
                        onConfirm = { deleted.set(true) },
                        onDismiss = {},
                    )
                } else {
                    DeleteChoiceDialog(
                        itemName = "notes.md",
                        onMoveToTrash = {},
                        onRequestPermanentDelete = { confirmationRequested = true },
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("library_request_permanent_delete").performClick()
        composeRule.onNodeWithTag("library_permanent_delete_entry_dialog").assertExists()
        composeRule.onNodeWithTag("library_permanent_delete_confirm").performClick()
        assertTrue(deleted.get())
    }
}
