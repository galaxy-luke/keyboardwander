package com.keyboardwander.ipc;

import com.keyboardwander.ipc.ITranslateCallback;

interface ITranslateService {
    void listDownloadedModels(ITranslateCallback callback);
    void checkPairReady(String sourceLang, String targetLang, ITranslateCallback callback);
    void downloadLanguage(String langCode, ITranslateCallback callback);
    void deleteLanguage(String langCode, ITranslateCallback callback);
    void translate(long requestId, String sourceLang, String targetLang, String text, ITranslateCallback callback);
    oneway void releaseTranslators();
}
