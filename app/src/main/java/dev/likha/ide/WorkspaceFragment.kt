package dev.likha.ide

import androidx.appcompat.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.textfield.TextInputEditText
import dev.likha.core.workspace.Project
import dev.likha.core.workspace.ProjectRepository
import dev.likha.core.workspace.SnapshotInfo
import dev.likha.core.workspace.WorkspaceException
import dev.likha.core.workspace.WorkspaceManager
import dev.likha.core.workspace.WorkspacePaths
import dev.likha.core.workspace.WorkspaceStore
import dev.likha.core.workspace.WorkspaceZip
import java.io.File
import java.util.concurrent.Executors

/** Workspace dashboard: root switcher, templates, recents, search and zip/.alp import-export. */
class WorkspaceFragment : Fragment() {

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var refreshGeneration = 0

    private lateinit var workspaceRootText: TextView
    private lateinit var searchInput: EditText
    private lateinit var projectsList: RecyclerView
    private lateinit var workspaceEmpty: TextView
    private lateinit var workspaceLoading: View
    private lateinit var templateRow: LinearLayout
    private var projectsAdapter: ProjectAdapter? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) applySafRoot(uri)
    }

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importArchive(uri)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        workspaceRootText = view.findViewById(R.id.workspace_root_text)
        searchInput = view.findViewById(R.id.search_input)
        projectsList = view.findViewById(R.id.projects_list)
        workspaceEmpty = view.findViewById(R.id.workspace_empty)
        workspaceLoading = view.findViewById(R.id.workspace_loading)
        templateRow = view.findViewById(R.id.template_row)

        val adapter = ProjectAdapter(
            onClick = { project, file ->
                val host = activity as? MainActivity ?: return@ProjectAdapter
                if (project == null) {
                    if (!file.isNullOrEmpty()) host.openInEditor(file)
                } else {
                    host.openInEditor(file ?: "${project.id}/${project.entry}")
                }
            },
            onMenu = { project, anchor -> showProjectMenu(project, anchor) },
        )
        projectsAdapter = adapter
        projectsList.layoutManager = LinearLayoutManager(requireContext())
        projectsList.adapter = adapter

        buildTemplateCards()

        view.findViewById<Button>(R.id.btn_root_internal).setOnClickListener {
            val appContext = requireContext().applicationContext
            WorkspaceManager.get(appContext).useInternalRoot()
            Toast.makeText(requireContext(), R.string.workspace_root_internal_set, Toast.LENGTH_SHORT).show()
            refresh()
        }
        view.findViewById<Button>(R.id.btn_root_folder).setOnClickListener {
            runCatching { folderPicker.launch(null) }.onFailure {
                Toast.makeText(requireContext(), R.string.root_picker_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<Button>(R.id.btn_import_archive).setOnClickListener {
            runCatching { importPicker.launch(arrayOf("*/*")) }.onFailure {
                Toast.makeText(requireContext(), R.string.import_picker_failed, Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<Button>(R.id.btn_export_workspace).setOnClickListener { exportWorkspace() }
        view.findViewById<ExtendedFloatingActionButton>(R.id.fab_new_project).setOnClickListener {
            showNewProjectDialog("Blank")
        }
        searchInput.doAfterTextChanged { refresh() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (view != null) refresh()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun postUi(block: () -> Unit) {
        val host = activity ?: return
        host.runOnUiThread {
            if (isAdded && view != null) block()
        }
    }

    private fun refresh() {
        if (view == null) return
        val appContext = requireContext().applicationContext
        val query = searchInput.text?.toString()?.trim().orEmpty()
        val generation = ++refreshGeneration
        workspaceLoading.visibility = View.VISIBLE
        executor.execute {
            val manager = WorkspaceManager.get(appContext)
            val store = manager.store()
            val rows = buildRows(store, query)
            val rootLabel = if (manager.isUsingSaf()) {
                store.displayName
            } else {
                appContext.getString(R.string.workspace_root_internal) + " · " + store.displayName
            }
            postUi {
                if (generation != refreshGeneration) return@postUi
                workspaceLoading.visibility = View.GONE
                workspaceRootText.text = getString(R.string.workspace_root_label, rootLabel)
                projectsAdapter?.submit(rows)
                if (rows.isEmpty()) {
                    workspaceEmpty.visibility = View.VISIBLE
                    workspaceEmpty.text = if (query.isEmpty()) {
                        getString(R.string.workspace_empty)
                    } else {
                        getString(R.string.workspace_no_results, query)
                    }
                } else {
                    workspaceEmpty.visibility = View.GONE
                }
            }
        }
    }

    private fun buildRows(store: WorkspaceStore, query: String): List<ProjectAdapter.Row> {
        val projects = ProjectRepository(store).list()
        if (query.isBlank()) return projects.map { ProjectAdapter.Row(it) }
        val q = query.trim()
        val rows = ArrayList<ProjectAdapter.Row>()
        val projectIds = projects.map { it.id }.toHashSet()
        for (project in projects) {
            val direct = project.name.contains(q, ignoreCase = true) ||
                project.id.contains(q, ignoreCase = true) ||
                project.packageName.contains(q, ignoreCase = true) ||
                project.template.contains(q, ignoreCase = true)
            if (direct) {
                rows.add(ProjectAdapter.Row(project))
                continue
            }
            val match = runCatching {
                store.listRecursive(project.id).firstOrNull {
                    !it.isDirectory && WorkspacePaths.isEditableText(it.path) && it.path.contains(q, ignoreCase = true)
                }
            }.getOrNull()
            if (match != null) rows.add(ProjectAdapter.Row(project, match.path))
        }
        val loose = runCatching {
            store.listRecursive("").filter { entry ->
                if (entry.isDirectory || !WorkspacePaths.isEditableText(entry.path)) return@filter false
                if (!entry.path.contains(q, ignoreCase = true)) return@filter false
                val top = entry.path.substringBefore('/')
                top !in projectIds && top !in setOf("build", "plugins", "snapshots", "android", "mcp")
            }
        }.getOrDefault(emptyList())
        for (entry in loose.take(30)) rows.add(ProjectAdapter.Row(null, entry.path))
        return rows
    }

    private fun buildTemplateCards() {
        val ctx = context ?: return
        templateRow.removeAllViews()
        val templates = listOf(
            Triple("Blank", R.string.template_blank, R.string.template_blank_desc),
            Triple("Material3", R.string.template_material3, R.string.template_material3_desc),
            Triple("Canvas", R.string.template_canvas, R.string.template_canvas_desc),
            Triple("Service", R.string.template_service, R.string.template_service_desc),
        )
        for ((key, titleRes, descRes) in templates) {
            val card = MaterialCardView(ctx).apply {
                setRadius(UiUtils.dp(ctx, 16).toFloat())
                setStrokeWidth(UiUtils.dp(ctx, 1))
                setCardBackgroundColor(UiUtils.color(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE6EEEB.toInt()))
                setStrokeColor(UiUtils.color(ctx, com.google.android.material.R.attr.colorOutlineVariant, 0xFFC4CFC9.toInt()))
                cardElevation = 0f
                isClickable = true
                isFocusable = true
                setOnClickListener { showNewProjectDialog(key) }
            }
            val inner = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiUtils.dp(ctx, 14), UiUtils.dp(ctx, 12), UiUtils.dp(ctx, 14), UiUtils.dp(ctx, 12))
            }
            val title = TextView(ctx).apply {
                text = ctx.getString(titleRes)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(UiUtils.color(ctx, com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt()))
            }
            val desc = TextView(ctx).apply {
                text = ctx.getString(descRes)
                textSize = 12f
                setTextColor(UiUtils.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
            }
            inner.addView(title)
            inner.addView(desc)
            card.addView(inner)
            val params = LinearLayout.LayoutParams(UiUtils.dp(ctx, 176), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = UiUtils.dp(ctx, 8)
            }
            templateRow.addView(card, params)
        }
    }

    private fun showNewProjectDialog(templateKey: String) {
        val ctx = context ?: return
        val content = LayoutInflater.from(ctx).inflate(R.layout.dialog_new_project, null)
        val nameInput = content.findViewById<TextInputEditText>(R.id.np_name)
        val group = content.findViewById<RadioGroup>(R.id.np_templates)
        val checked = when (templateKey.lowercase()) {
            "material3" -> R.id.rb_np_material3
            "canvas" -> R.id.rb_np_canvas
            "service" -> R.id.rb_np_service
            else -> R.id.rb_np_blank
        }
        group.check(checked)
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.new_project_title)
            .setView(content)
            .setPositiveButton(R.string.new_project_create, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    nameInput.error = getString(R.string.new_project_name_required)
                    return@setOnClickListener
                }
                val key = when (group.checkedRadioButtonId) {
                    R.id.rb_np_material3 -> "Material3"
                    R.id.rb_np_canvas -> "Canvas"
                    R.id.rb_np_service -> "Service"
                    else -> "Blank"
                }
                dialog.dismiss()
                createProject(name, key)
            }
        }
        dialog.show()
    }

    private fun createProject(name: String, templateKey: String) {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching {
                ProjectRepository(WorkspaceManager.get(appContext).store()).newProject(name, templateKey)
            }
            postUi {
                val project = result.getOrNull()
                if (project != null) {
                    Toast.makeText(requireContext(), getString(R.string.new_project_created, project.name), Toast.LENGTH_SHORT).show()
                    refresh()
                    (activity as? MainActivity)?.openInEditor("${project.id}/${project.entry}")
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.generic_error, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun applySafRoot(uri: Uri) {
        val appContext = context?.applicationContext ?: return
        executor.execute {
            val result = runCatching { WorkspaceManager.get(appContext).useSafRoot(uri) }
            postUi {
                if (result.isSuccess) {
                    Toast.makeText(requireContext(), R.string.workspace_root_changed, Toast.LENGTH_SHORT).show()
                    refresh()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.workspace_root_failed, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun importArchive(uri: Uri) {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching {
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw WorkspaceException("Empty stream")
                val name = DocumentFile.fromSingleUri(appContext, uri)?.name ?: uri.lastPathSegment ?: "import.zip"
                val store = WorkspaceManager.get(appContext).store()
                WorkspaceZip.importZip(store, bytes, name)
            }
            postUi {
                val imported = result.getOrNull()
                if (imported != null) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.workspace_imported, imported.project.name, imported.files),
                        Toast.LENGTH_SHORT,
                    ).show()
                    refresh()
                    (activity as? MainActivity)?.openInEditor("${imported.projectId}/${imported.project.entry}")
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.import_failed, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun exportWorkspace() {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching {
                val bytes = WorkspaceZip.exportWorkspace(WorkspaceManager.get(appContext).store())
                val dir = File(appContext.cacheDir, "exports").also { it.mkdirs() }
                val file = File(dir, "likha-workspace-${System.currentTimeMillis()}.zip")
                file.writeBytes(bytes)
                file
            }
            postUi {
                val file = result.getOrNull()
                if (file != null) {
                    ShareUtils.shareFile(requireContext(), file, "application/zip", getString(R.string.workspace_exported))
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.export_failed, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun exportProject(project: Project) {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching {
                val bytes = WorkspaceZip.exportProject(WorkspaceManager.get(appContext).store(), project.id)
                val dir = File(appContext.cacheDir, "exports").also { it.mkdirs() }
                val file = File(dir, "${project.id}.zip")
                file.writeBytes(bytes)
                file
            }
            postUi {
                val file = result.getOrNull()
                if (file != null) {
                    ShareUtils.shareFile(requireContext(), file, "application/zip", getString(R.string.project_export_zip))
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.export_failed, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun showProjectMenu(project: Project, anchor: View) {
        val ctx = context ?: return
        val popup = PopupMenu(ctx, anchor)
        popup.menu.add(0, MENU_BUILD, 0, R.string.project_build_apk)
        popup.menu.add(0, MENU_EXPORT, 1, R.string.project_export_zip)
        popup.menu.add(0, MENU_SNAPSHOTS, 2, R.string.project_snapshots)
        popup.menu.add(0, MENU_DELETE, 3, R.string.project_delete)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_BUILD -> BuildController.show(requireContext(), project.id)
                MENU_EXPORT -> exportProject(project)
                MENU_SNAPSHOTS -> showSnapshots(project.id, project.name)
                MENU_DELETE -> confirmDelete(project)
            }
            true
        }
        popup.show()
    }

    private fun confirmDelete(project: Project) {
        val ctx = context ?: return
        MaterialAlertDialogBuilder(ctx)
            .setTitle(getString(R.string.project_delete_title, project.name))
            .setMessage(R.string.project_delete_confirm)
            .setPositiveButton(R.string.action_delete) { _, _ -> deleteProject(project) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun deleteProject(project: Project) {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching {
                val manager = WorkspaceManager.get(appContext)
                val snapshot = manager.snapshots().snapshot(project.id, "pre-delete")
                ProjectRepository(manager.store()).delete(project.id)
                snapshot
            }
            postUi {
                val snapshot = result.getOrNull()
                val error = result.exceptionOrNull()
                if (error != null) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.generic_error, error.message ?: error.javaClass.simpleName),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    val message = if (snapshot != null) {
                        getString(R.string.project_deleted_snapshot, project.name, snapshot.name)
                    } else {
                        getString(R.string.project_deleted, project.name)
                    }
                    Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
    }

    private fun showSnapshots(projectId: String, projectName: String) {
        val ctx = context ?: return
        val content = LayoutInflater.from(ctx).inflate(R.layout.dialog_snapshots, null)
        val list = content.findViewById<LinearLayout>(R.id.snapshots_list)
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(getString(R.string.snapshots_title, projectName))
            .setView(content)
            .setNegativeButton(R.string.action_close, null)
            .create()
        dialog.show()
        loadSnapshotsInto(list, dialog, projectId)
    }

    private fun loadSnapshotsInto(list: LinearLayout, dialog: AlertDialog, projectId: String) {
        val appContext = requireContext().applicationContext
        list.removeAllViews()
        list.addView(TextView(list.context).apply {
            text = getString(R.string.loading)
            setTextColor(UiUtils.color(list.context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
        })
        executor.execute {
            val items = runCatching { WorkspaceManager.get(appContext).snapshots().list(projectId) }.getOrDefault(emptyList())
            postUi {
                if (!dialog.isShowing) return@postUi
                renderSnapshots(list, dialog, projectId, items)
            }
        }
    }

    private fun renderSnapshots(list: LinearLayout, dialog: AlertDialog, projectId: String, items: List<SnapshotInfo>) {
        list.removeAllViews()
        val ctx = list.context
        if (items.isEmpty()) {
            list.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.snapshots_empty)
                textSize = 14f
                setTextColor(UiUtils.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
                setPadding(0, UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8))
            })
            return
        }
        val onSurface = UiUtils.color(ctx, com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt())
        val onSurfaceVariant = UiUtils.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt())
        for (info in items) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8))
            }
            val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            column.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.snapshots_reason, info.reason, UiUtils.formatTime(info.timestamp))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onSurface)
            })
            column.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.snapshots_meta, info.name, ShareUtils.formatBytes(ctx, info.sizeBytes))
                textSize = 12f
                setTextColor(onSurfaceVariant)
            })
            row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val restore = Button(ctx).apply {
                text = ctx.getString(R.string.snapshots_restore)
                isAllCaps = false
                setOnClickListener {
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle(R.string.snapshots_restore_title)
                        .setMessage(getString(R.string.snapshots_restore_confirm, info.name))
                        .setPositiveButton(R.string.snapshots_restore) { _, _ -> restoreSnapshot(list, dialog, projectId, info.name) }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                }
            }
            row.addView(restore)
            list.addView(row)
        }
    }

    private fun restoreSnapshot(list: LinearLayout, dialog: AlertDialog, projectId: String, snapshotName: String) {
        val appContext = requireContext().applicationContext
        executor.execute {
            val result = runCatching { WorkspaceManager.get(appContext).snapshots().restore(projectId, snapshotName) }
            postUi {
                if (result.isSuccess) {
                    Toast.makeText(requireContext(), R.string.snapshots_restored, Toast.LENGTH_SHORT).show()
                    refresh()
                } else {
                    val error = result.exceptionOrNull()
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.snapshots_restore_failed, error?.message ?: error?.javaClass?.simpleName.orEmpty()),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (dialog.isShowing) loadSnapshotsInto(list, dialog, projectId)
            }
        }
    }

    companion object {
        private const val MENU_BUILD = 1
        private const val MENU_EXPORT = 2
        private const val MENU_SNAPSHOTS = 3
        private const val MENU_DELETE = 4
    }
}
