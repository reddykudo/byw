location = /api/v1/payments/verify {
    if ($request_method !~ ^(POST)$) { return 405; }
    limit_req zone=verify burst=3 nodelay;
    proxy_pass https://payment;
}
location = /api/v1/webhooks/razorpay {
    if ($request_method !~ ^(POST)$) { return 405; }
    limit_req zone=hook burst=40 nodelay;
    client_max_body_size 256k;
    client_body_buffer_size 256k;
    set $signature $http_x_razorpay_signature;
    set $event_id $http_x_razorpay_event_id;
    proxy_pass https://payment;
}
