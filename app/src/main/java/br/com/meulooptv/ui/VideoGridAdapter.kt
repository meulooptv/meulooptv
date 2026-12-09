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
import br.com.meulooptv.cloud.CloudPlaylist
import br.com.meulooptv.cloud.CloudVideo
import br.com.meulooptv.core.TimeFormat
import br.com.meulooptv.domain.LoopMode
import kotlinx.coroutines.CoroutineScope

/** Um cartão da tela inicial: um vídeo ou uma sequência de vídeos. */
sealed interface HomeItem {
    val key: String

    data class Video(val video: CloudVideo) : HomeItem {
        override val key get() = "v:" + video.id
    }

    data class Sequence(val playlist: CloudPlaylist, val videos: List<CloudVideo>) : HomeItem {
        override val key get() = "s:" + playlist.id
    }
}

/** Grade da tela inicial: miniatura grande + nome. OK no controle toca. */
class VideoGridAdapter(
    private val scope: CoroutineScope,
    private val onPick: (HomeItem) -> Unit,
) : ListAdapter<HomeItem, VideoGridAdapter.Holder>(Diff) {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val title: TextView = view.findViewById(R.id.title)
        val sub: TextView = view.findViewById(R.id.sub)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        when (val item = getItem(position)) {
            is HomeItem.Video -> {
                val v = item.video
                holder.title.text = (if (v.favorite) "★ " else "") + v.title.ifBlank { "Vídeo" }
                holder.sub.text = when {
                    v.mode == LoopMode.FULL_VIDEO_INFINITE -> "Vídeo inteiro"
                    v.endMs == null -> "${TimeFormat.format(v.startMs)} até o fim"
                    else -> "${TimeFormat.format(v.startMs)} – ${TimeFormat.format(v.endMs)}"
                }
                holder.itemView.contentDescription = v.title
                ThumbnailLoader.load(scope, ThumbnailLoader.url(v.youtubeId), holder.thumb)
            }
            is HomeItem.Sequence -> {
                val n = item.videos.size
                holder.title.text = "🔁 " + item.playlist.title.ifBlank { "Sequência" }
                holder.sub.text = "$n vídeo${if (n == 1) "" else "s"} em sequência"
                holder.itemView.contentDescription = item.playlist.title
                ThumbnailLoader.load(scope, ThumbnailLoader.url(item.videos.first().youtubeId), holder.thumb)
            }
        }
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onPick(getItem(pos))
        }
    }

    private object Diff : DiffUtil.ItemCallback<HomeItem>() {
        override fun areItemsTheSame(a: HomeItem, b: HomeItem) = a.key == b.key
        override fun areContentsTheSame(a: HomeItem, b: HomeItem) = a == b
    }
}
