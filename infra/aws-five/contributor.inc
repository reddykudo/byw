location ~ "^/api/v1/public/contributors/[a-z0-9]{7,20}$" {
    if ($request_method !~ ^(GET)$) { return 405; }
    limit_req zone=general burst=10 nodelay;
    proxy_pass https://contributor;
}
location ~ "^/images/contributors/[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}[.]webp$" {
    if ($request_method != GET) { return 405; }
    limit_req zone=general burst=10 nodelay;
    proxy_pass https://contributor;
}

# The authenticated dashboard shares the hostname, never the public API credentials.
location ~ "^/api/v1/contributors/(session|csrf|login|logout|me(/(password|payment-accounts|dashboard|transactions(/[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-4[a-fA-F0-9]{3}-[89abAB][a-fA-F0-9]{3}-[a-fA-F0-9]{12})?))?)$" {
    if ($dashboard_method = 0) { return 405; }
    if ($dashboard_origin = 0) { return 403; }
    set $dashboard_cookie $http_cookie;
    set $dashboard_csrf $http_x_csrf_token;
    limit_req zone=general burst=10 nodelay;
    proxy_pass https://contributor;
}
location = /api/v1/contributors/me/profile {
    if ($request_method != PATCH) { return 405; }
    if ($dashboard_origin = 0) { return 403; }
    set $dashboard_cookie $http_cookie;
    set $dashboard_csrf $http_x_csrf_token;
    client_max_body_size 6m;
    limit_req zone=general burst=5 nodelay;
    proxy_pass https://contributor;
}
