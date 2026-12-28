"""截图测试用的最小 WebDAV 服务器：HTTPS + Basic 认证，只给模拟器里的应用用。"""
import base64, email.utils, os, shutil, ssl, sys
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote, unquote, urlsplit
from xml.sax.saxutils import escape

ROOT = os.path.abspath(sys.argv[1])
AUTH = "Basic " + base64.b64encode(b"demo:demo").decode()


class Handler(SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def local(self, url=None):
        path = unquote(urlsplit(url or self.path).path)
        if path != "/dav" and not path.startswith("/dav/"):
            return None
        full = os.path.normpath(os.path.join(ROOT, path[4:].lstrip("/")))
        return full if full == ROOT or full.startswith(ROOT + os.sep) else None

    def reply(self, code, body=b"", headers=()):
        self.send_response(code)
        for key, value in headers:
            self.send_header(key, value)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def target(self):
        """认证并定位；失败时已经回复。"""
        length = int(self.headers.get("Content-Length") or 0)
        self.body = self.rfile.read(length) if length else b""
        if self.headers.get("Authorization") != AUTH:
            self.reply(401, headers=[("WWW-Authenticate", 'Basic realm="dav"')])
            return None
        path = self.local()
        if path is None:
            self.reply(404)
        return path

    def do_PROPFIND(self):
        path = self.target()
        if path is None:
            return
        if not os.path.exists(path):
            return self.reply(404)
        names = [path]
        if os.path.isdir(path) and self.headers.get("Depth") != "0":
            names += [os.path.join(path, n) for n in sorted(os.listdir(path))]
        items = []
        for name in names:
            rel = os.path.relpath(name, ROOT)
            href = "/dav/" + ("" if rel == "." else quote(rel))
            folder = os.path.isdir(name)
            if folder and not href.endswith("/"):
                href += "/"
            stat = os.stat(name)
            kind = "<d:collection/>" if folder else ""
            size = "" if folder else f"<d:getcontentlength>{stat.st_size}</d:getcontentlength>"
            items.append(
                f"<d:response><d:href>{escape(href)}</d:href><d:propstat><d:prop>"
                f"<d:resourcetype>{kind}</d:resourcetype>{size}"
                f"<d:getlastmodified>{email.utils.formatdate(stat.st_mtime, usegmt=True)}</d:getlastmodified>"
                "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
            )
        xml = '<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">' + "".join(items) + "</d:multistatus>"
        self.reply(207, xml.encode(), [("Content-Type", "application/xml; charset=utf-8")])

    def do_GET(self):
        # 冒充应用更新源：和 GitHub 一样不需要认证
        if self.path.startswith("/update/"):
            file = os.path.join(os.path.dirname(ROOT), "update", os.path.basename(self.path))
            if not os.path.isfile(file):
                return self.reply(404)
            with open(file, "rb") as f:
                return self.reply(200, f.read())
        path = self.target()
        if path is None:
            return
        if not os.path.isfile(path):
            return self.reply(404)
        with open(path, "rb") as f:
            data = f.read()
        total, code = len(data), 200
        headers = [("Accept-Ranges", "bytes"), ("ETag", f'"{total}"')]
        wanted = self.headers.get("Range", "")
        if wanted.startswith("bytes="):
            first, _, last = wanted[6:].partition("-")
            start = int(first) if first else total - int(last)
            end = int(last) if first and last else total - 1
            if start >= total:
                return self.reply(416)
            data, code = data[start:end + 1], 206
            headers.append(("Content-Range", f"bytes {start}-{start + len(data) - 1}/{total}"))
        try:
            self.reply(code, data, headers)
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            self.close_connection = True

    def do_PUT(self):
        path = self.target()
        if path is None:
            return
        with open(path, "wb") as f:
            f.write(self.body)
        self.reply(201)

    def do_MKCOL(self):
        path = self.target()
        if path is None:
            return
        if os.path.exists(path):
            return self.reply(405)
        os.mkdir(path)
        self.reply(201)

    def do_DELETE(self):
        path = self.target()
        if path is None:
            return
        shutil.rmtree(path) if os.path.isdir(path) else os.remove(path)
        self.reply(204)


if __name__ == "__main__":
    server = ThreadingHTTPServer(("0.0.0.0", 8443), Handler)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(sys.argv[2], sys.argv[3])
    server.socket = context.wrap_socket(server.socket, server_side=True)
    server.serve_forever()
