// Hands memory the allocator is keeping for reuse back to the system.

#include <jni.h>
#include <malloc.h>

// Not in the NDK's header below API 28 and 34; an Android without one answers 0 and does nothing.
#ifndef M_PURGE
#define M_PURGE (-101)
#endif
#ifndef M_PURGE_ALL
#define M_PURGE_ALL (-104)
#endif

extern "C" JNIEXPORT jboolean JNICALL
Java_com_music_bitchord_data_NativeMemory_nativePurge(JNIEnv* /* env */, jclass /* clazz */) {
  return mallopt(M_PURGE_ALL, 0) == 1 || mallopt(M_PURGE, 0) == 1;
}
