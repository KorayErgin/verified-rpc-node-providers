package com.example.custody.alert.controller;

import com.example.custody.alert.dto.AlertResponse;
import com.example.custody.alert.service.AlertService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/alerts")
@RequiredArgsConstructor
public class AlertController {
    private final AlertService alertService;

    @GetMapping
    public List<AlertResponse> list(@RequestParam(required = false) String status) {
        return alertService.list(status);
    }
}
