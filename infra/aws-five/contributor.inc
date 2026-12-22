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
