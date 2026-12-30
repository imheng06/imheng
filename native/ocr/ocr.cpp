// The thin layer between the app and Tesseract. Images arrive as grey pixels, one byte each.
#include <jni.h>
#include <string>
#include <tesseract/baseapi.h>
#include <tesseract/ocrclass.h>
#include <tesseract/resultiterator.h>

struct Ocr { tesseract::TessBaseAPI api; volatile bool stop = false; };
static bool cancelled(void* p, int) { return static_cast<Ocr*>(p)->stop; }

// Java strings are UTF-16; NewStringUTF would break on characters outside the basic plane.
static jbyteArray bytes(JNIEnv* e, const std::string& s) { jbyteArray a = e->NewByteArray((jsize) s.size()); if (a) e->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte*>(s.data())); return a; }

extern "C" JNIEXPORT jlong JNICALL Java_app_mynotes_media_Tesseract_open(JNIEnv* e, jclass, jstring dir, jstring lang) {
    const char* d = e->GetStringUTFChars(dir, nullptr); const char* l = e->GetStringUTFChars(lang, nullptr);
    auto* o = new Ocr();
    bool ok = o->api.Init(d, l, tesseract::OEM_LSTM_ONLY) == 0;
    e->ReleaseStringUTFChars(dir, d); e->ReleaseStringUTFChars(lang, l);
    if (!ok) { delete o; return 0; }
    return reinterpret_cast<jlong>(o);
}

// One line per text line: left, top, right, bottom, confidence and text, separated by tabs. An empty line ends a paragraph.
extern "C" JNIEXPORT jbyteArray JNICALL Java_app_mynotes_media_Tesseract_read(JNIEnv* e, jclass, jlong h, jbyteArray px, jint w, jint ht, jint mode, jint dpi) {
    auto* o = reinterpret_cast<Ocr*>(h);
    if (!o || e->GetArrayLength(px) < (jlong) w * ht) return nullptr;
    jbyte* p = e->GetByteArrayElements(px, nullptr); if (!p) return nullptr;
    o->stop = false;
    o->api.SetPageSegMode(static_cast<tesseract::PageSegMode>(mode));
    o->api.SetImage(reinterpret_cast<unsigned char*>(p), w, ht, 1, w);
    o->api.SetSourceResolution(dpi);
    tesseract::ETEXT_DESC m; m.cancel = cancelled; m.cancel_this = o;
    bool ok = o->api.Recognize(&m) == 0 && !o->stop;
    std::string out;
    if (ok) if (tesseract::ResultIterator* it = o->api.GetIterator()) {
        do {
            char* t = it->GetUTF8Text(tesseract::RIL_TEXTLINE); if (!t) continue;
            std::string s(t); delete[] t; while (!s.empty() && (s.back() == '\n' || s.back() == ' ')) s.pop_back();
            for (char& c : s) if (c == '\n' || c == '\t') c = ' ';
            if (s.empty()) continue;
            int l, tp, r, b; it->BoundingBox(tesseract::RIL_TEXTLINE, &l, &tp, &r, &b);
            out += std::to_string(l) + '\t' + std::to_string(tp) + '\t' + std::to_string(r) + '\t' + std::to_string(b) + '\t' + std::to_string((int) it->Confidence(tesseract::RIL_TEXTLINE)) + '\t' + s + '\n';
            if (it->IsAtFinalElement(tesseract::RIL_PARA, tesseract::RIL_TEXTLINE)) out += '\n';
        } while (it->Next(tesseract::RIL_TEXTLINE));
        delete it;
    }
    o->api.Clear();
    e->ReleaseByteArrayElements(px, p, JNI_ABORT);
    return ok ? bytes(e, out) : nullptr;
}

extern "C" JNIEXPORT void JNICALL Java_app_mynotes_media_Tesseract_cancel(JNIEnv*, jclass, jlong h) { if (h) reinterpret_cast<Ocr*>(h)->stop = true; }
extern "C" JNIEXPORT void JNICALL Java_app_mynotes_media_Tesseract_close(JNIEnv*, jclass, jlong h) { if (auto* o = reinterpret_cast<Ocr*>(h)) { o->api.End(); delete o; } }
