# Office Word

Editor dokumen .docx ringan untuk Android, tampilan mendekati
MobiOffice/OfficeSuite, difokuskan pada dokumen teks seperti light novel.

Full Kotlin. Format proyek module.toml, dibangun memakai ApkBuild di HP.

## Cara kerja

Docx adalah ZIP berisi XML (OOXML). Aplikasi ini membacanya langsung tanpa
library besar (tanpa Apache POI/docx4j, tanpa LibreOffice/WebView), dan
menyimpan dengan mengganti word/document.xml saja, sehingga gambar, style,
header/footer, dan margin dari file asli tetap utuh. Simpan selalu sebagai
file baru, file asli tidak ditimpa.

## Sudah jalan (Tahap 0-1)

- Layar utama: Buka Dokumen, Buat Baru, daftar terakhir dibuka
- Buka .docx dari penyimpanan atau dari file manager
- Tampilan halaman putih, paragraf dan gambar ilustrasi tampil
- Edit teks per paragraf, tambah paragraf
- Bold, italic, underline, ukuran huruf, rata kiri/tengah/kanan
- Simpan sebagai .docx baru

## Sudah jalan juga (Tahap 3)

- Style Heading1/Heading2/Normal dari tombol Heading
- Daftar isi dari heading, ketuk untuk lompat ke bab
- Bullet dan nomor dasar
- Sisip gambar dari penyimpanan ke dalam docx
- Page break
- Header/footer dokumen tampil di halaman
- Ekspor ke PDF A4
- Library tambahan di module.toml: lifecycle-runtime-ktx,
  kotlinx-coroutines-android (baca/simpan/ekspor di latar belakang), dan
  recyclerview (hanya paragraf yang terlihat yang dibuat tampilannya,
  jadi dokumen ribuan paragraf tetap ringan dibuka dan di-scroll).
  Gambar ilustrasi juga di-decode diperkecil supaya hemat RAM

## Mesin layout lite

Tombol Halaman mengaktifkan mesin layout buatan sendiri (LayoutEngine.kt +
PageView.kt): style resolver dari styles.xml, pengukuran teks, pemotongan
baris, pagination A4 sesuai margin dokumen, renderer Canvas, zoom cubit,
tampilan kanvas gelap seperti OfficeSuite (latar arang, kertas putih
berbingkai tipis dengan bayangan halus, header/footer miring), zoom cubit 10% sampai 400% (zoom out jauh menampilkan banyak halaman
seperti grid OfficeSuite, ketuk halaman untuk zoom masuk, indikator persen
di pojok), dan edit langsung di mode halaman seperti OfficeSuite: ketuk teks untuk
menaruh kursor, lalu ketik dengan keyboard, hapus, dan Enter membelah
paragraf. Hasil edit sama tersimpan ke docx.

## Belum

- Mode baca/edit, cari dan ganti teks, undo/redo, autosave draf (Tahap 2)
- Tabel, footnote, komentar, track changes (Tahap 4)

Pembagian halaman mendekati Word, tidak identik. Dokumen dengan tabel rumit
atau layout kompleks bisa tampil tidak sempurna.
