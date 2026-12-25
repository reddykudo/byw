"""One local sandbox login, with no password or cookie in command arguments."""
import getpass
import http.client
from http.cookies import SimpleCookie
import json


def check_login(password):
    cookies = SimpleCookie()

    def request(path, method="GET", data=None, token=None):
        headers = {"Cookie": "; ".join(m.OutputString(attrs=[]) for m in cookies.values())}
        if token:
            headers[token["headerName"]] = token["token"]
        if data:
            headers["Content-Type"] = "application/json"
        connection = http.client.HTTPConnection("127.0.0.1", 8081, timeout=20)
        try:
            connection.request(method, "/api/v1/contributors/" + path, json.dumps(data) if data else None, headers)
            response = connection.getresponse()
            for cookie in response.headers.get_all("Set-Cookie", []):
                cookies.load(cookie)
            if response.status != 200:
                raise SystemExit(f"{path} returned HTTP {response.status}. Deployment is still running.")
            return json.loads(response.read())["data"]
        finally:
            connection.close()

    request("login", "POST", {"email": "dummyuser@example.test", "password": password}, request("csrf"))
    try:
        if not request("session")["authenticated"]:
            raise SystemExit("Session verification failed")
    finally:
        request("logout", "POST", token=request("csrf"))
    print("Dummy login, session and logout passed.")


if __name__ == "__main__":
    secret = getpass.getpass("Dummy login password (Enter to skip): ")
    if secret:
        check_login(secret)
