package dev.likha.ide

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import dev.likha.core.workspace.Project
import dev.likha.core.workspace.WorkspacePaths

/** RecyclerView adapter for workspace projects and matching workspace files. */
class ProjectAdapter(
    private val onClick: (Project?, String?) -> Unit,
    private val onMenu: (Project, View) -> Unit,
) : RecyclerView.Adapter<ProjectAdapter.Holder>() {

    data class Row(val project: Project?, val matchedFile: String? = null)

    private val items = ArrayList<Row>()

    fun submit(rows: List<Row>) {
        items.clear()
        items.addAll(rows)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_project, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = items[position]
        val ctx = holder.itemView.context
        val project = row.project
        if (project != null) {
            holder.name.text = project.name
            holder.meta.text = if (row.matchedFile != null) {
                ctx.getString(R.string.workspace_file_match_detail, row.matchedFile)
            } else {
                ctx.getString(
                    R.string.project_meta,
                    UiUtils.templateLabel(ctx, project.template),
                    project.packageName,
                    project.version,
                )
            }
            holder.more.visibility = View.VISIBLE
            holder.more.setOnClickListener { onMenu(project, holder.more) }
        } else {
            val path = row.matchedFile.orEmpty()
            holder.name.text = WorkspacePaths.fileName(path)
            holder.meta.text = ctx.getString(R.string.workspace_file_match_detail, path)
            holder.more.visibility = View.INVISIBLE
            holder.more.setOnClickListener(null)
        }
        holder.itemView.setOnClickListener { onClick(project, row.matchedFile) }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.project_name)
        val meta: TextView = view.findViewById(R.id.project_meta)
        val more: ImageButton = view.findViewById(R.id.project_more)
    }
}
