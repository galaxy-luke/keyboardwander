package com.keyboardwander.ipc;

import com.keyboardwander.ipc.ITranslateCallback;

interface ITranslateService {
    oneway void listDownloadedModels(ITranslateCallback callback);
    oneway void checkPairReady(String sourceLang, String targetLang, ITranslateCallback callback);
    oneway void downloadLanguage(String langCode, ITranslateCallback callback);
    oneway void deleteLanguage(String langCode, ITranslateCallback callback);
    oneway void translate(long requestId, String sourceLang, String targetLang, String text, ITranslateCallback callback);
    oneway void releaseTranslators();
}
