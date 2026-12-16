package com.keyboardwander.ipc;

oneway interface ITranslateCallback {
    void onTranslated(long requestId, String sourceLang, String targetLang, String translatedText);
    void onPairStatus(String sourceLang, String targetLang, boolean ready, in String[] missingLangs);
    void onDownloadedModels(in String[] langCodes);
    void onDownloadStatus(String langCode, boolean downloaded, String detail);
    void onError(long requestId, int errorCode, String detail);
}
