package com.example.markdowneditor

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.markdowneditor.data.library.TestWorkspaceDocuments
import com.example.markdowneditor.viewmodel.LibraryViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExternalAndProjectTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun projectsAreCreatedAtDefaultRootAndSettingPersists() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.MANAGE_DOCUMENTS)
        val container = (rule.activity.application as MarkdownEditorApplication).container
        val resolver = rule.activity.contentResolver
        try {
            TestWorkspaceDocuments.reset(resolver)
            container.settingsRepository.setWorkspaceTreeUri(TestWorkspaceDocuments.treeUri.toString())
            lateinit var vm: LibraryViewModel
            instrumentation.runOnMainSync {
                vm = LibraryViewModel(container.workspaceRepository, container.recentDocumentsRepository,
                    container.trashRepository, container.settingsRepository)
                vm.setVisible(true)
            }
            withTimeout(10_000) { while (vm.uiState.value.path.isEmpty()) delay(20) }
            for (name in listOf("项目甲", "项目乙")) {
                instrumentation.runOnMainSync { vm.createProject(name) }
                withTimeout(10_000) { while (vm.uiState.value.currentDirectory?.name != name) delay(20) }
                assertEquals(2, vm.uiState.value.path.size)
            }
            val root = container.workspaceRepository.openWorkspace(TestWorkspaceDocuments.treeUri)
            assertEquals(setOf("项目甲", "项目乙"), container.workspaceRepository
                .listChildren(TestWorkspaceDocuments.treeUri, root.uri).map { it.name }.toSet())
            assertEquals(TestWorkspaceDocuments.treeUri.toString(),
                container.settingsRepository.workspaceTreeUri.first())
        } finally {
            container.settingsRepository.setWorkspaceTreeUri(null)
            TestWorkspaceDocuments.reset(resolver)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ExternalOpenTest {
    @Test fun viewAndShareColdStarts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = Uri.parse("content://markdown-editor-test/demo.md")
        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) {
            context.contentResolver.openOutputStream(uri, "wt")!!.use {
                it.write("external document $action".toByteArray())
            }
            val intent = Intent(action).apply {
                if (action == Intent.ACTION_VIEW) setDataAndType(uri, "text/markdown")
                else { type = "text/markdown"; putExtra(Intent.EXTRA_STREAM, uri) }
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            assertTrue(context.packageManager.queryIntentActivities(intent, 0)
                .any { it.activityInfo.packageName == context.packageName })
            intent.setClass(context, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            androidx.test.core.app.ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                var opened = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
                while (!opened && android.os.SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity { activity ->
                        val vm = androidx.lifecycle.ViewModelProvider(activity)[
                            com.example.markdowneditor.viewmodel.EditorViewModel::class.java]
                        opened = vm.editorState.text.toString() == "external document $action"
                    }
                    if (!opened) android.os.SystemClock.sleep(20)
                }
                assertTrue("External document not loaded for $action", opened)
            }
            runBlocking {
                (context.applicationContext as MarkdownEditorApplication).container
                    .recentDocumentsRepository.remove(uri.toString())
            }
        }
    }
}
