// Relie le moteur d'assemblage à Fusion.kt. Rien n'est décidé ici : les nombres passent d'un côté à l'autre.
#include <android/bitmap.h>
#include <jni.h>

#include <new>
#include <stdexcept>

#include "fusion/photo.h"
#include "fusion/roll.h"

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

/** Largeur, hauteur, puis les quatre couleurs du motif ; noir, blanc, et bruit attendu. */
Sensor sensor(JNIEnv* env, jintArray sizes, jfloatArray levels) {
    const auto box = ints(env, sizes);
    const auto level = floats(env, levels);
    if (box.size() != 6 || level.size() != 4) throw std::invalid_argument("capteur incomplet");
    return {box[0], box[1], {box[2], box[3], box[4], box[5]}, level[0], level[1], {level[2], level[3]}};
}

/** @param stride octets d'une ligne à la suivante. */
const uint16_t* raw(JNIEnv* env, jobject buffer, jint stride, const Sensor& sensor) {
    const auto* pixels = static_cast<const uint16_t*>(env->GetDirectBufferAddress(buffer));
    // La dernière ligne peut s'arrêter à son dernier pixel.
    if (pixels == nullptr || env->GetDirectBufferCapacity(buffer) < static_cast<jlong>(stride) * (sensor.height - 1) + static_cast<jlong>(2) * sensor.width) throw std::invalid_argument("image RAW incomplète");
    return pixels;
}

/** Nombres qui décrivent les plans d'une image : octets d'une ligne à la suivante, la même chose pour les couleurs, et d'une couleur à la suivante. */
constexpr size_t STRIDES = 3;

/**
 * Une image de la rafale : RAW quand elle n'a qu'un plan, développée par le téléphone quand elle en a trois.
 *
 * @param first rang de son premier plan. @param curve la courbe à l'envers d'une image développée.
 */
Shot shot(JNIEnv* env, jobjectArray planes, jsize first, bool developed, const jint* strides, const Sensor& sensor, const jfloat* curve, jfloat exposure) {
    const auto plane = [&](jsize i) {
        const jobject buffer = env->GetObjectArrayElement(planes, first + i);
        const std::pair found{env->GetDirectBufferAddress(buffer), env->GetDirectBufferCapacity(buffer)};
        env->DeleteLocalRef(buffer);
        return found;
    };
    const auto whole = [](const std::pair<void*, jlong>& plane, jlong needed) {
        // La dernière ligne peut s'arrêter à son dernier pixel.
        if (plane.first == nullptr || plane.second < needed) throw std::invalid_argument("image incomplète");
        return plane.first;
    };
    if (!developed) return {static_cast<const uint16_t*>(whole(plane(0), static_cast<jlong>(strides[0]) * (sensor.height - 1) + static_cast<jlong>(2) * sensor.width)), strides[0] / 2, exposure};
    if (strides[1] <= 0 || strides[2] <= 0) throw std::invalid_argument("couleurs incomplètes");
    const jlong side = static_cast<jlong>(strides[1]) * (sensor.height / 2 - 1) + static_cast<jlong>(strides[2]) * (sensor.width / 2 - 1) + 1;
    return {nullptr, 0, exposure, {
        static_cast<const uint8_t*>(whole(plane(0), static_cast<jlong>(strides[0]) * (sensor.height - 1) + sensor.width)),
        static_cast<const uint8_t*>(whole(plane(1), side)), static_cast<const uint8_t*>(whole(plane(2), side)), strides[0], strides[1], strides[2], curve,
    }};
}

/** Les courbes à l'envers des images développées, l'une après l'autre. Une image RAW n'en a pas. */
std::vector<jfloat> curves(JNIEnv* env, jfloatArray array, size_t images) {
    auto all = floats(env, array);
    if (all.size() != images * Developed::LEVELS) throw std::invalid_argument("courbe incomplète");
    return all;
}

/** Échelle, décalage et courbure. */
Frame frame(const std::vector<jfloat>& all) { return {all[0], all[1], all[2], all[3], all[4]}; }

/** Les cinq nombres du cadre, puis la partie du viseur à garder. */
View view(JNIEnv* env, jfloatArray array) {
    const auto box = floats(env, array);
    if (box.size() != 7 || !(box[0] > .01f) || !(box[5] > 0) || !(box[6] > 0)) throw std::invalid_argument("cadre impossible");
    return {frame(box), box[5], box[6]};
}

/** Donne à [work] les pixels d'une image d'Android, puis les lui reprend. */
template <typename F>
void paint(JNIEnv* env, jobject bitmap, F work) {
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) throw std::invalid_argument("image d'un autre format");
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) throw std::invalid_argument("image inaccessible");
    const struct Lock {
        JNIEnv* env;
        jobject bitmap;
        ~Lock() { AndroidBitmap_unlockPixels(env, bitmap); }
    } lock{env, bitmap};
    work(static_cast<uint8_t*>(pixels), static_cast<int>(info.width), static_cast<int>(info.height), static_cast<int>(info.stride));
}

/** Kotlin garde l'adresse sous forme de nombre. */
const Negative& negative(jlong handle) { return *reinterpret_cast<const Negative*>(handle); }  // NOLINT(performance-no-int-to-ptr)

}  // namespace

extern "C" {

/**
 * @param undone les courbes à l'envers des images développées. @param progress quatre octets où suivre le nombre d'images déjà assemblées, ou null.
 * @return l'adresse de la rafale assemblée, à rendre avec close.
 */
JNIEXPORT jlong JNICALL Java_be_elbejjati_camera_engine_Fusion_assemble(JNIEnv* env, jobject, jobjectArray planes, jintArray strides, jfloatArray exposures, jfloatArray preferences, jintArray sizes, jfloatArray levels, jfloatArray colors, jfloatArray undone, jobject progress) {
    return guarded(env, [&]() -> jlong {
        const auto stride = ints(env, strides);
        const auto exposure = floats(env, exposures), prefer = floats(env, preferences);
        const size_t count = exposure.size(), given = static_cast<size_t>(env->GetArrayLength(planes));
        const bool developed = given == 3 * count;
        if (count == 0 || (given != count && !developed) || stride.size() != STRIDES * count || prefer.size() != count) throw std::invalid_argument("rafale incomplète");
        const Sensor all = sensor(env, sizes, levels);
        const auto lights = curves(env, undone, developed ? count : 0);
        std::vector<Shot> shots(count);
        for (size_t i = 0; i < count; ++i) shots[i] = shot(env, planes, static_cast<jsize>(developed ? 3 * i : i), developed, &stride[STRIDES * i], all, lights.data() + (developed ? i * Developed::LEVELS : 0), exposure[i]);
        auto* finished = progress == nullptr ? nullptr : static_cast<int*>(env->GetDirectBufferAddress(progress));
        const auto told = [finished](int done) {
            if (finished != nullptr) __atomic_store_n(finished, done, __ATOMIC_RELAXED);
        };
        return reinterpret_cast<jlong>(new Negative(assemble(shots, prefer, all, light(env, colors), assemblers(), told)));
    });
}

/** @param seen clarté du viseur, de 0 à 1, ou -1. */
JNIEXPORT void JNICALL Java_be_elbejjati_camera_engine_Fusion_glimpse(JNIEnv* env, jobject, jobjectArray planes, jintArray strides, jintArray sizes, jfloatArray levels, jfloatArray colors, jfloatArray undone, jfloat seen, jfloatArray box, jobject bitmap) {
    guarded(env, [&] {
        const Sensor all = sensor(env, sizes, levels);
        const auto stride = ints(env, strides);
        const bool developed = env->GetArrayLength(planes) == 3;
        const auto lights = curves(env, undone, developed ? 1 : 0);
        if (stride.size() != STRIDES) throw std::invalid_argument("image incomplète");
        const Shot alone = shot(env, planes, 0, developed, stride.data(), all, lights.data(), 1);
        const Light scene = light(env, colors);
        const View part = view(env, box);
        paint(env, bitmap, [&](uint8_t* out, int width, int height, int line) { glimpse(alone, all, scene, seen, part, out, width, height, line, assemblers()); });
    });
}

/**
 * Cherche dans une image RAW ce que montre le viseur au même instant.
 *
 * @param view image du viseur en gris. @param guess les cinq nombres du cadre supposé.
 * @return ceux du cadre trouvé, puis la confiance qu'il mérite.
 */
JNIEXPORT jfloatArray JNICALL Java_be_elbejjati_camera_engine_Fusion_survey(JNIEnv* env, jobject, jobject image, jint stride, jintArray sizes, jfloatArray levels, jbyteArray view, jint width, jint height, jfloatArray guess) {
    return guarded(env, [&]() -> jfloatArray {
        const Sensor all = sensor(env, sizes, levels);
        const auto start = floats(env, guess);
        const auto seen = values<jbyte>(env, view, &JNIEnv::GetByteArrayRegion);
        if (start.size() != 5 || width < 64 || height < 64 || seen.size() < static_cast<size_t>(width) * height) throw std::invalid_argument("image du viseur incomplète");
        const Survey found = survey({raw(env, image, stride, all), stride / 2, 1}, all, reinterpret_cast<const uint8_t*>(seen.data()), width, height, frame(start), surveyors());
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

/** @param seen clarté du viseur, de 0 à 1, ou -1. @param bitmap en ARGB_8888 : sa taille est celle de la photo. */
JNIEXPORT void JNICALL Java_be_elbejjati_camera_engine_Fusion_develop(JNIEnv* env, jobject, jlong handle, jfloatArray colors, jint hdr, jint look, jfloat seen, jfloatArray box, jobject bitmap) {
    guarded(env, [&] {
        const Light scene = light(env, colors);
        const Style style{static_cast<Hdr>(hdr), static_cast<Look>(look), seen};
        const View part = view(env, box);
        paint(env, bitmap, [&](uint8_t* out, int width, int height, int line) { develop(negative(handle), scene, style, part, out, width, height, line, developers()); });
    });
}

/** Les octets qui permettent de retrouver cette rafale assemblée plus tard. */
JNIEXPORT jbyteArray JNICALL Java_be_elbejjati_camera_engine_Fusion_pack(JNIEnv* env, jobject, jlong handle) {
    return guarded(env, [&]() -> jbyteArray {
        const std::vector<uint8_t> bytes = pack(negative(handle), developers());
        const auto size = static_cast<jsize>(bytes.size());
        const jbyteArray out = env->NewByteArray(size);
        if (out != nullptr) env->SetByteArrayRegion(out, 0, size, reinterpret_cast<const jbyte*>(bytes.data()));
        return out;
    });
}

JNIEXPORT jlong JNICALL Java_be_elbejjati_camera_engine_Fusion_unpackAll(JNIEnv* env, jobject, jbyteArray bytes) {
    return guarded(env, [&]() -> jlong {
        const auto all = values<jbyte>(env, bytes, &JNIEnv::GetByteArrayRegion);
        return reinterpret_cast<jlong>(new Negative(unpack(reinterpret_cast<const uint8_t*>(all.data()), all.size(), developers())));
    });
}

JNIEXPORT void JNICALL Java_be_elbejjati_camera_engine_Fusion_close(JNIEnv*, jobject, jlong handle) { delete &negative(handle); }

}  // extern "C"
