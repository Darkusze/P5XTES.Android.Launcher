// Copyright (c) 2026 XtraCube
#ifndef FUSIONCORE_JAVA_H
#define FUSIONCORE_JAVA_H
#include <jni.h>

#define GET_JAVA_STRING(env, javaString, assignment) \
    do { \
        if (javaString) { \
            const char *chars = (env)->GetStringUTFChars(javaString, nullptr); \
            if (chars) { \
                assignment = std::string(chars); \
                (env)->ReleaseStringUTFChars(javaString, chars); \
            } else { \
                assignment.clear(); \
            } \
        } else { \
            assignment.clear(); \
        } \
    } while(0)

JNIEnv* getJNIEnv();

jclass find_class_in_app_classloader(JNIEnv *env, const char *className);

jobject get_fusion_config(JNIEnv *env);

jint getStaticResourceId(JNIEnv* env, const char *name);

jobject getUnityActivity(JNIEnv* env);

void setLoadingState(bool enabled);

void setLoadingText(const char *text);

#endif //FUSIONCORE_JAVA_H
