package com.example.documentocr.client;

import java.util.List;
import java.util.function.Consumer;

public interface VisionModel {
    ModelResult ask(String prompt, List<byte[]> images, Consumer<String> onToken);
}