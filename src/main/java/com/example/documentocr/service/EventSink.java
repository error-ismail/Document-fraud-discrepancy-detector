package com.example.documentocr.service;

interface EventSink {
    void send(String event, Object data);
    void complete();
}