package com.feidu.proxy;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class RulesStore {
    private static final Object LOCK = new Object();
    private final Context context;
    private final AtomicFile imported;

    RulesStore(Context context) {
        this.context = context.getApplicationContext();
        imported = new AtomicFile(new File(this.context.getFilesDir(), "subscription-rules.yaml"));
    }

    String load() throws IOException {
        synchronized (LOCK) {
            if (imported.getBaseFile().exists()
                    || new File(imported.getBaseFile().getPath() + ".bak").exists()) {
                try (InputStream input = imported.openRead()) {
                    return ClashConfig.readRules(input);
                }
            }
            try (InputStream input = context.getAssets().open("clash-rules.yaml")) {
                return ClashConfig.readRules(input);
            }
        }
    }

    void importRules(InputStream input) throws IOException {
        String rules = ClashConfig.readRules(input);
        synchronized (LOCK) {
            FileOutputStream output = null;
            try {
                output = imported.startWrite();
                output.write(rules.getBytes(StandardCharsets.UTF_8));
                imported.finishWrite(output);
            } catch (IOException failure) {
                if (output != null) imported.failWrite(output);
                throw failure;
            }
        }
    }

    String config(String host, int port) throws IOException {
        return ClashConfig.generate(host, port, load());
    }
}
