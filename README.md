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

## Belum

- Mode baca/edit, cari dan ganti teks, undo/redo, autosave draf (Tahap 2)
- Style judul bab lengkap, daftar isi, bullet/numbering, sisip gambar,
  page break, ekspor PDF (Tahap 3)
- Tabel, footnote, komentar, track changes (Tahap 4)

Pembagian halaman mendekati Word, tidak identik. Dokumen dengan tabel rumit
atau layout kompleks bisa tampil tidak sempurna.
