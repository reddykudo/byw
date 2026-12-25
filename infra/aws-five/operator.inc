# Private Worker binding only. The default contributor Worker rejects this prefix.
location ~ "^/api/v1/operator/(categories|payment-accounts|contributors(/[a-f0-9-]{36}(/status|/password-reset|/payment-accounts/[a-f0-9-]{36})?)?)$" {
    if ($http_x_manager_key = "") { return 404; }
    if ($request_method !~ ^(GET|POST|PATCH)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    client_max_body_size 7m;
    proxy_request_buffering off;
    proxy_http_version 1.1;
    proxy_set_header Host contributor;
    proxy_set_header Content-Type $http_content_type;
    proxy_set_header X-Internal-API-Key $http_x_manager_key;
    proxy_set_header X-Request-ID $http_x_request_id;
    rewrite ^/api/v1/operator/(.*)$ /internal/v1/operator/$1 break;
    proxy_pass https://contributor;
}

location ~ "^/api/v1/operator/(pricing|items(/[a-f0-9-]{36})?|commissions)$" {
    if ($http_x_manager_key = "") { return 404; }
    if ($request_method !~ ^(GET|POST|PATCH)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    client_max_body_size 4k;
    proxy_request_buffering off;
    proxy_http_version 1.1;
    proxy_set_header Host orders;
    proxy_set_header Content-Type $http_content_type;
    proxy_set_header X-Internal-API-Key $http_x_manager_key;
    proxy_set_header X-Request-ID $http_x_request_id;
    rewrite ^/api/v1/operator/(.*)$ /internal/v1/operator/$1 break;
    proxy_pass https://orders;
}

location ~ "^/api/v1/operator/transactions$" {
    if ($http_x_manager_key = "") { return 404; }
    if ($request_method !~ ^(GET)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    client_max_body_size 4k;
    proxy_request_buffering off;
    proxy_http_version 1.1;
    proxy_set_header Host orders;
    proxy_set_header Content-Type $http_content_type;
    proxy_set_header X-Internal-API-Key $http_x_manager_key;
    proxy_set_header X-Request-ID $http_x_request_id;
    rewrite ^/api/v1/operator/(.*)$ /internal/v1/operator/$1 break;
    proxy_pass https://orders;
}

location ~ "^/api/v1/operator/payment-investigations/[a-f0-9-]{36}$" {
    if ($http_x_manager_key = "") { return 404; }
    if ($request_method !~ ^(GET)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    client_max_body_size 4k;
    proxy_request_buffering off;
    proxy_http_version 1.1;
    proxy_set_header Host payment;
    proxy_set_header Content-Type $http_content_type;
    proxy_set_header X-Internal-API-Key $http_x_manager_key;
    proxy_set_header X-Request-ID $http_x_request_id;
    rewrite ^/api/v1/operator/(.*)$ /internal/v1/operator/$1 break;
    proxy_pass https://payment;
}
