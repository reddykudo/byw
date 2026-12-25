location = /api/v1/appreciation-items {
    if ($request_method !~ ^(GET)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    proxy_pass https://orders;
}
location = /api/v1/orders/price-preview {
    if ($request_method !~ ^(POST)$) { return 405; }
    limit_req zone=preview burst=5 nodelay;
    client_max_body_size 1k;
    proxy_pass https://orders;
}
location = /api/v1/orders {
    if ($request_method !~ ^(POST)$) { return 405; }
    limit_req zone=createorder burst=3 nodelay;
    set $idem $http_idempotency_key;
    proxy_pass https://orders;
}
location ~ ^/api/v1/orders/[a-fA-F0-9-]+$ {
    if ($request_method !~ ^(GET)$) { return 405; }
    limit_req zone=statusread burst=5 nodelay;
    proxy_pass https://orders;
}
location ~ ^/api/v1/orders/[a-fA-F0-9-]+/retry$ {
    if ($request_method !~ ^(POST)$) { return 405; }
    client_max_body_size 1k;
    limit_req zone=retryorder burst=3 nodelay;
    set $idem $http_idempotency_key;
    proxy_pass https://orders;
}

location = /api/v1/webhooks/whatsapp {
    if ($request_method !~ ^(GET|POST)$) { return 405; }
    if ($args != "") { return 400; }
    limit_req zone=hook burst=40 nodelay;
    client_max_body_size 256k;
    client_body_buffer_size 256k;
    set $meta_signature $http_x_hub_signature_256;
    set $meta_verify $http_x_whatsapp_verify;
    set $meta_challenge $http_x_whatsapp_challenge;
    proxy_pass https://orders;
}
