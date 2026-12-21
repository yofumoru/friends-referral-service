"""Проверка локального сервиса через HTTP. Создаёт два аккаунта с уникальными адресами."""
import http.cookiejar
import json
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:" + str(int(sys.argv[1]) if len(sys.argv) > 1 else 8080)
run = secrets.token_hex(5)


class Client:
    def __init__(self, name):
        self.name = name
        self.http = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.account = {"email": f"{name}-{run}@example.test", "password": secrets.token_hex(12)}

    def call(self, method, path, body=None, expected=200, csrf=True):
        headers = {}
        if method != "GET" and csrf:
            token = self.call("GET", "/api/auth/csrf")
            headers[token["headerName"]] = token["token"]
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
        try:
            response = self.http.open(request, timeout=10)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            raw = response.read()
            if response.status != expected:
                raise RuntimeError(f"{method} {path}: {response.status}, expected {expected}")
            if path != "/api/auth/csrf":
                print(self.name, method, path.split("?")[0], response.status)
            return json.loads(raw) if raw else None

    def register(self, code=None):
        url = "/api/auth/register"
        if code:
            url += "?" + urllib.parse.urlencode({"ref": code})
        self.id = self.call("POST", url, self.account, 201)["id"]
        self.call("POST", "/api/auth/login", self.account)
        check(self.call("GET", "/api/auth/me")["id"] == self.id)


def check(condition):
    if not condition:
        raise RuntimeError("Unexpected response data")


a, b = Client("anna"), Client("maxim")
a.call("GET", "/api/friends", expected=401)
a.call("POST", "/api/auth/register", a.account, 403, csrf=False)
a.register()
a.call("POST", "/api/auth/register", a.account, 409)
invite = a.call("POST", "/api/referrals/code")
check(a.call("POST", "/api/referrals/code") == invite)
query = urllib.parse.urlsplit(invite["link"]).query
code = urllib.parse.parse_qs(query)["ref"][0]
check(code == invite["code"])
b.call("POST", "/api/auth/register?ref=missing-" + run, b.account, 400)
b.register(code)
history = a.call("GET", "/api/referrals/invited")
check([item["id"] for item in history] == [b.id])
check(b.call("GET", "/api/referrals/invited") == [])

requests = "/api/friend-requests"
body = {"recipientId": a.id}
a.call("POST", requests, body, 400)
first = b.call("POST", requests, body)
check(b.call("POST", requests, body) == first)
check(a.call("GET", requests + "/incoming") == [first])
old = requests + "/" + str(first["id"])
b.call("POST", old + "/accept", expected=404)
check(a.call("POST", old + "/reject")["status"] == "REJECTED")
a.call("POST", old + "/accept", expected=409)
second = b.call("POST", requests, body)
check(first["id"] != second["id"])
accept = requests + "/" + str(second["id"]) + "/accept"
for _ in range(2):
    a.call("POST", accept, expected=204)
for owner, friend in [(a, b), (b, a)]:
    check(owner.call("GET", "/api/friends") == [{"id": friend.id, "email": friend.account["email"]}])
for _ in range(2):
    a.call("DELETE", "/api/friends/" + str(b.id), expected=204)
a.call("POST", accept, expected=204)
check(a.call("GET", "/api/friends") == b.call("GET", "/api/friends") == [])
check(a.call("GET", "/api/referrals/invited") == history)
for client in [a, b]:
    client.call("POST", "/api/auth/logout", expected=204)
    client.call("GET", "/api/auth/me", expected=401)
print("OK")
