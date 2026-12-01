package com.intan.bkksmkn6.ui

import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData   // BARU
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.intan.bkksmkn6.data.ApiClient
import com.intan.bkksmkn6.data.Berita
import com.intan.bkksmkn6.data.ListResponse
import com.intan.bkksmkn6.data.Lowongan
import com.intan.bkksmkn6.data.Perusahaan
import com.intan.bkksmkn6.util.ApiEror
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

abstract class PagedViewModel<T> : ViewModel() {

    private val _items = MutableLiveData<List<T>>(emptyList())
    val items: LiveData<List<T>> = _items

    private val _loading = MutableLiveData(false)
    val loading: LiveData<Boolean> = _loading

    private val _loadingMore = MutableLiveData(false)
    val loadingMore: LiveData<Boolean> = _loadingMore

    private val _error = MutableLiveData<String?>(null)
    val error: LiveData<String?> = _error

    var query: String? = null
    var type: String? = null

    // ===== BARU: penyaringan di aplikasi =====
    protected var muatSemuaHalaman = false

    /** Subclass boleh menimpa ini untuk menyaring daftar. Bawaan: semua lolos. */
    protected open fun cocok(item: T): Boolean = true

    private val _versiFilter = MutableLiveData(0)

    /** Daftar yang sudah tersaring. Fragment mengamati ini. */
    val tampil = MediatorLiveData<List<T>>().apply {
        fun update() {
            value = _items.value.orEmpty().filter { cocok(it) }
        }
        addSource(_items) { update() }
        addSource(_versiFilter) { update() }
    }

    /** Panggil setelah mengubah [type]; menyaring ulang tanpa memuat dari server. */
    fun terapkanFilter() {
        _versiFilter.value = (_versiFilter.value ?: 0) + 1
    }
    // =========================================

    private var started = false
    private var page = 0
    private var totalPages = 1
    private var job: Job? = null

    protected abstract suspend fun fetch(page: Int, perPage: Int): ListResponse<T>

    fun loadInitial() {
        if (started) return
        started = true
        refresh()
    }

    /** Muat ulang dari halaman 1. [clear] = true untuk mengosongkan daftar lebih dulu (cari/filter). */
    fun refresh(clear: Boolean = false) {
        started = true
        job?.cancel()
        page = 0
        totalPages = 1
        _loadingMore.value = false
        if (clear) _items.value = emptyList()
        load()
    }

    fun loadMore() {
        if (_loading.value == true || _loadingMore.value == true) return
        if (page == 0 || page >= totalPages) return
        load()
    }

    fun clearError() {
        _error.value = null
    }

    private fun load() {
        val next = page + 1
        if (next == 1) _loading.value = true else _loadingMore.value = true
        _error.value = null
        job = viewModelScope.launch {
            try {
                val res = fetch(next, PER_PAGE)
                page = res.meta?.page ?: next
                totalPages = res.meta?.totalPages ?: 1
                val baru = res.data.orEmpty()
                _items.value = if (next == 1) baru else _items.value.orEmpty() + baru
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = ApiEror.message(e)
            } finally {
                if (isActive) {
                    _loading.value = false
                    _loadingMore.value = false
                }
            }
            // BARU: lanjut otomatis ke halaman berikutnya
            if (muatSemuaHalaman && isActive && _error.value == null && page < totalPages) {
                load()
            }
        }
    }

    companion object {
        const val PER_PAGE = 10
    }
}

private fun String?.orNullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

class JobsViewModel : PagedViewModel<Lowongan>() {

    init {
        muatSemuaHalaman = true   // ambil semua halaman supaya hasil filter lengkap
    }

    private fun bersihkan(s: String?): String =
        (s ?: "").lowercase().replace(Regex("[^a-z]"), "")

    /** "type" dari ListFragment: null = Semua, selain itu = label chip. */
    override fun cocok(item: Lowongan): Boolean {
        val label = type ?: return true
        val t = bersihkan(item.type)
        return when (label) {
            "Penuh Waktu" -> t == "penuhwaktu" || t == "fulltime"
            "Paruh Waktu" -> t == "paruhwaktu" || t == "parttime"
            "Kontrak"     -> t == "kontrak" || t == "contract"
            "Magang"      -> t == "magang" || t == "internship"
            else          -> t == bersihkan(label)
        }
    }

    override suspend fun fetch(page: Int, perPage: Int): ListResponse<Lowongan> {
        // Selalu minta semua jenis (null), penyaringan dilakukan di aplikasi
        val res = ApiClient.api.jobs(page, perPage, null)
        // log sementara: nilai "type" asli dari server (boleh dihapus)
        android.util.Log.d("TIPE", res.data.orEmpty().map { it.type }.distinct().toString())
        return res
    }
}

class NewsViewModel : PagedViewModel<Berita>() {
    override suspend fun fetch(page: Int, perPage: Int) =
        ApiClient.api.news(page, perPage, query.orNullIfBlank())
}

class CompaniesViewModel : PagedViewModel<Perusahaan>() {
    override suspend fun fetch(page: Int, perPage: Int) =
        ApiClient.api.companies(page, perPage, query.orNullIfBlank())
}