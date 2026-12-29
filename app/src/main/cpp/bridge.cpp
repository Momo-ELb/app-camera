// Relie le moteur d'assemblage à Fusion.kt. Rien n'est décidé ici : les nombres passent d'un côté à l'autre.
#include <android/bitmap.h>
#include <jni.h>

#include <new>
#include <stdexcept>

#include "fusion/photo.h"

using namespace fusion;

namespace {

/**
 * Deux équipes : pendant qu'une photo se développe, la rafale suivante s'assemble. Chacune prend la priorité du fil qui
 * l'utilise en premier.
 */
const Crew& assemblers() {
    static const Crew crew;
    return crew;
}

const Crew& developers() {
    static const Crew crew;
    return crew;
}

/** Pendant le viseur, deux cœurs suffisent : la mesure n'est pas pressée. */
const Crew& surveyors() {
    static const Crew crew(2);
    return crew;
}

/** Une erreur du C++ devient une exception de Kotlin, au lieu de faire tomber l'app. */
template <typename F>
auto guarded(JNIEnv* env, F work) -> decltype(work()) {
    const char* type = "java/lang/IllegalArgumentException";
    const char* what = "";
    try {
        return work();
    } catch (const std::bad_alloc&) {
        type = "java/lang/OutOfMemoryError", what = "pas assez de mémoire pour assembler la photo";
    } catch (const std::invalid_argument& wrong) {
        what = wrong.what();
    }
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass(type), what);
    return decltype(work())();
}

template <typename T, typename A>
std::vector<T> values(JNIEnv* env, A array, void (JNIEnv::*get)(A, jsize, jsize, T*)) {
    std::vector<T> all(env->GetArrayLength(array));
    (env->*get)(array, 0, static_cast<jsize>(all.size()), all.data());
    return all;
}

std::vector<jfloat> floats(JNIEnv* env, jfloatArray array) { return values<jfloat>(env, array, &JNIEnv::GetFloatArrayRegion); }
std::vector<jint> ints(JNIEnv* env, jintArray array) { return values<jint>(env, array, &JNIEnv::GetIntArrayRegion); }

/** Trois gains, puis les neuf valeurs de la matrice. */
Light light(JNIEnv* env, jfloatArray array) {
    const auto all = floats(env, array);
    if (all.size() != 12) throw std::invalid_argument("couleurs de la scène incomplètes");
    Light light{};
    std::copy_n(all.begin(), 3, light.gains.begin());
    std::copy_n(all.begin() + 3, 9, light.matrix.begin());
    return light;
}

/** Échelle, décalage et courbure. */
Frame frame(const std::vector<jfloat>& all) { return {all[0], all[1], all[2], all[3], all[4]}; }

/** Kotlin garde l'adresse sous forme de nombre. */
const Negative& negative(jlong handle) { return *reinterpret_cast<const Negative*>(handle); }  // NOLINT(performance-no-int-to-ptr)

}  // namespace

extern "C" {

/**
 * @param sensor largeur, hauteur, puis les quatre couleurs du motif. @param levels noir, blanc, bruit shot et read attendus.
 * @return l'adresse de la rafale assemblée, à rendre avec close.
 */
JNIEXPORT jlong JNICALL Java_be_elbejjati_camera_engine_Fusion_assemble(JNIEnv* env, jobject, jobjectArray images, jintArray strides, jfloatArray exposures, jfloatArray preferences, jintArray sensor, jfloatArray levels, jfloatArray colors) {
    return guarded(env, [&]() -> jlong {
        const auto stride = ints(env, strides), box = ints(env, sensor);
        const auto exposure = floats(env, exposures), prefer = floats(env, preferences), level = floats(env, levels);
        const auto count = static_cast<size_t>(env->GetArrayLength(images));
        if (count == 0 || stride.size() != count || exposure.size() != count || prefer.size() != count || box.size() != 6 || level.size() != 4) throw std::invalid_argument("rafale incomplète");
        const Sensor all{box[0], box[1], {box[2], box[3], box[4], box[5]}, level[0], level[1], {level[2], level[3]}};
        std::vector<Shot> shots(count);
        for (size_t i = 0; i < count; ++i) {
            const jobject buffer = env->GetObjectArrayElement(images, static_cast<jsize>(i));
            const auto* pixels = static_cast<const uint16_t*>(env->GetDirectBufferAddress(buffer));
            // La dernière ligne peut s'arrêter à son dernier pixel.
            const jlong needed = static_cast<jlong>(stride[i]) * (all.height - 1) + static_cast<jlong>(2) * all.width;
            if (pixels == nullptr || env->GetDirectBufferCapacity(buffer) < needed) throw std::invalid_argument("image RAW incomplète");
            shots[i] = {pixels, stride[i] / 2, exposure[i]};
            env->DeleteLocalRef(buffer);
        }
        return reinterpret_cast<jlong>(new Negative(assemble(shots, prefer, all, light(env, colors), assemblers())));
    });
}

/**
 * Cherche dans une image RAW ce que montre le viseur au même instant.
 *
 * @param view image du viseur en gris. @param guess les cinq nombres du cadre supposé.
 * @return ceux du cadre trouvé, puis la confiance qu'il mérite.
 */
JNIEXPORT jfloatArray JNICALL Java_be_elbejjati_camera_engine_Fusion_survey(JNIEnv* env, jobject, jobject image, jint stride, jintArray sensor, jfloatArray levels, jbyteArray view, jint width, jint height, jfloatArray guess) {
    return guarded(env, [&]() -> jfloatArray {
        const auto box = ints(env, sensor);
        const auto level = floats(env, levels), start = floats(env, guess);
        const auto seen = values<jbyte>(env, view, &JNIEnv::GetByteArrayRegion);
        const auto* pixels = static_cast<const uint16_t*>(env->GetDirectBufferAddress(image));
        if (box.size() != 6 || level.size() != 4 || start.size() != 5 || width < 64 || height < 64 || seen.size() < static_cast<size_t>(width) * height || pixels == nullptr || env->GetDirectBufferCapacity(image) < static_cast<jlong>(stride) * (box[1] - 1) + static_cast<jlong>(2) * box[0]) {
            throw std::invalid_argument("image du viseur incomplète");
        }
        const Sensor all{box[0], box[1], {box[2], box[3], box[4], box[5]}, level[0], level[1], {level[2], level[3]}};
        const Survey found = survey({pixels, stride / 2, 1}, all, reinterpret_cast<const uint8_t*>(seen.data()), width, height, frame(start), surveyors());
        const Frame& f = found.frame;
        const jfloat numbers[] = {f.scale, f.x, f.y, f.bend, f.curl, found.trust};
        const jfloatArray out = env->NewFloatArray(6);
        if (out != nullptr) env->SetFloatArrayRegion(out, 0, 6, numbers);
        return out;
    });
}

/** Référence, limite, bruit shot et read mesurés, et sa hausse dans les coins. */
JNIEXPORT jfloatArray JNICALL Java_be_elbejjati_camera_engine_Fusion_describe(JNIEnv* env, jobject, jlong handle) {
    const Negative& n = negative(handle);
    const jfloat all[] = {static_cast<jfloat>(n.reference), n.limit, n.grain.noise.shot, n.grain.noise.read, n.grain.at(1) / n.grain.at(0)};
    const jfloatArray out = env->NewFloatArray(5);
    if (out != nullptr) env->SetFloatArrayRegion(out, 0, 5, all);
    return out;
}

/** @param seen clarté du viseur, de 0 à 1, ou -1. @param view les cinq nombres du cadre, puis la partie du viseur à garder. @param bitmap en ARGB_8888 : sa taille est celle de la photo. */
JNIEXPORT void JNICALL Java_be_elbejjati_camera_engine_Fusion_develop(JNIEnv* env, jobject, jlong handle, jfloatArray colors, jint hdr, jint look, jfloat seen, jfloatArray view, jobject bitmap) {
    guarded(env, [&] {
        const Negative& n = negative(handle);
        const auto box = floats(env, view);
        AndroidBitmapInfo info{};
        if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) throw std::invalid_argument("image d'un autre format");
        if (box.size() != 7 || !(box[0] > .01f) || !(box[5] > 0) || !(box[6] > 0)) throw std::invalid_argument("cadre impossible");
        const Light scene = light(env, colors);
        void* pixels = nullptr;
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) throw std::invalid_argument("image inaccessible");
        const struct Lock {
            JNIEnv* env;
            jobject bitmap;
            ~Lock() { AndroidBitmap_unlockPixels(env, bitmap); }
        } lock{env, bitmap};
        const Style style{static_cast<Hdr>(hdr), static_cast<Look>(look), seen};
        develop(n, scene, style, View{frame(box), box[5], box[6]}, static_cast<uint8_t*>(pixels), static_cast<int>(info.width), static_cast<int>(info.height), static_cast<int>(info.stride), developers());
    });
}

JNIEXPORT void JNICALL Java_be_elbejjati_camera_engine_Fusion_close(JNIEnv*, jobject, jlong handle) { delete &negative(handle); }

}  // extern "C"
