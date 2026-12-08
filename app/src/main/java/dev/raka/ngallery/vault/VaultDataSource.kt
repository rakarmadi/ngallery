package dev.raka.ngallery.vault

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec

/** Plays vault videos straight from the encrypted file: seeks map to 64 KiB chunks, no plaintext on disk. URI: ngvault://<id> */
@UnstableApi
class VaultDataSource(private val vault: Vault) : BaseDataSource(false) {
    private var reader: ItemFile.Reader? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val r = vault.reader(dataSpec.uri.host ?: error("bad vault uri"))
        if (dataSpec.position < 0 || dataSpec.position > r.length) {
            r.close()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        reader = r
        position = dataSpec.position
        val available = r.length - position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length.coerceAtLeast(0L), available) else available
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        val r = reader ?: return C.RESULT_END_OF_INPUT
        val n = r.read(position, buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        reader?.let {
            it.close()
            reader = null
            transferEnded()
        }
    }

    class Factory(private val vault: Vault) : DataSource.Factory {
        override fun createDataSource(): DataSource = VaultDataSource(vault)
    }

    companion object {
        fun uri(id: String): Uri = Uri.parse("ngvault://$id")
    }
}
