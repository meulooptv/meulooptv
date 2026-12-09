package br.com.meulooptv.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import br.com.meulooptv.R
import br.com.meulooptv.cloud.CloudVideo
import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.domain.LoopMode
import kotlinx.coroutines.CoroutineScope

/** Grade de vídeos da tela inicial: miniatura grande + nome. OK no controle toca o vídeo. */
class VideoGridAdapter(
    private val scope: CoroutineScope,
    private val onPick: (CloudVideo) -> Unit,
) : ListAdapter<CloudVideo, VideoGridAdapter.Holder>(Diff) {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val title: TextView = view.findViewById(R.id.title)
        val sub: TextView = view.findViewById(R.id.sub)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val v = getItem(position)
        holder.title.text = (if (v.favorite) "★ " else "") + v.title.ifBlank { "Vídeo" }
        holder.sub.text = when {
            v.mode == LoopMode.FULL_VIDEO_INFINITE -> "Vídeo inteiro"
            v.endMs == null -> "${TimeFormat.format(v.startMs)} até o fim"
            else -> "${TimeFormat.format(v.startMs)} – ${TimeFormat.format(v.endMs)}"
        }
        holder.itemView.contentDescription = v.title
        holder.itemView.setOnClickListener { onPick(v) }
        ThumbnailLoader.load(scope, ThumbnailLoader.url(v.youtubeId), holder.thumb)
    }

    private object Diff : DiffUtil.ItemCallback<CloudVideo>() {
        override fun areItemsTheSame(a: CloudVideo, b: CloudVideo) = a.id == b.id
        override fun areContentsTheSame(a: CloudVideo, b: CloudVideo) = a == b
    }
}
