package com.example.demo01;

import java.util.List;

public record IntentResult(String intent, double confidence, List<String> entities) {}
