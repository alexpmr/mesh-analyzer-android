"""Envia um AAB ao teste interno do Google Play: play-upload.py ARQUIVO.aab VERSÃO

Usa a chave da conta de serviço em PLAY_SERVICE_ACCOUNT_JSON. Enquanto o app não tiver sido publicado, o Play só aceita a versão como rascunho; nesse caso
ela fica no Play Console à espera de alguém lançar. Nunca mexe em outra faixa.

play-upload.py --verificar confere a chave e o acesso: regrava a faixa como ela já está, pede ao Play que valide e
descarta tudo, sem publicar nada.

play-upload.py --ficha troca os textos e as imagens da página da loja em português pelos de play/ficha, sem mexer em versões.
"""
import base64
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

PACKAGE = "com.pt2vhf.meshanalyzer"
TRACK = "internal"
HOST = os.environ.get("PLAY_HOST", "https://androidpublisher.googleapis.com")
API = f"/androidpublisher/v3/applications/{PACKAGE}/edits"


class PlayError(Exception):
    pass


def encode(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=")


def sign_in():
    """Troca a chave da conta de serviço por um token de uma hora, sem precisar de papel nenhum no Google Cloud."""
    try:
        account = json.loads(os.environ["PLAY_SERVICE_ACCOUNT_JSON"])
        email, key, uri = account["client_email"], account["private_key"], account["token_uri"]
    except (KeyError, TypeError, ValueError):
        sys.exit("::error::O segredo PLAY_SERVICE_ACCOUNT_JSON falta ou não é a chave JSON de uma conta de serviço")
    now = int(time.time())
    claims = {"iss": email, "scope": "https://www.googleapis.com/auth/androidpublisher", "aud": uri,
              "iat": now, "exp": now + 3600}
    unsigned = b".".join(encode(json.dumps(part).encode()) for part in ({"alg": "RS256", "typ": "JWT"}, claims))
    with tempfile.NamedTemporaryFile("w") as file:
        file.write(key)
        file.flush()
        signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", file.name], input=unsigned,
                                   stdout=subprocess.PIPE, check=True).stdout
    form = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                   "assertion": (unsigned + b"." + encode(signature)).decode()}).encode()
    try:
        with urllib.request.urlopen(uri, data=form, timeout=60) as answer:
            token = json.load(answer)["access_token"]
    except urllib.error.HTTPError as error:
        sys.exit(f"::error::O Google recusou a chave. {error.code}: {error.read().decode(errors='replace')}")
    print("::add-mask::" + token)
    return token


def call(method, path, body=None, kind="application/json"):
    data = body if isinstance(body, bytes) else json.dumps(body).encode() if body is not None else b""
    request = urllib.request.Request(HOST + path, data=data, method=method, headers={
        "Authorization": "Bearer " + TOKEN, "Content-Type": kind})
    try:
        with urllib.request.urlopen(request, timeout=300) as answer:
            return json.loads(answer.read() or b"{}")
    except urllib.error.HTTPError as error:
        answer = error.read().decode(errors="replace")
        try:
            # Only the message: GitHub hides the braces of the whole answer, as the key of the secret has them too.
            answer = json.loads(answer)["error"]["message"]
        except (KeyError, TypeError, ValueError):
            pass
        raise PlayError(f"{error.code}: {answer}") from None


def send(bundle, version, notes, status):
    edit = call("POST", API, {})["id"]
    code = call("POST", f"/upload{API}/{edit}/bundles?uploadType=media", bundle, "application/octet-stream")["versionCode"]
    call("PUT", f"{API}/{edit}/tracks/{TRACK}", {"track": TRACK, "releases": [{
        "name": f"{version} ({code})", "versionCodes": [str(code)], "status": status,
        "releaseNotes": [{"language": "pt-BR", "text": notes}]}]})
    call("POST", f"{API}/{edit}:commit")
    return code


def check():
    try:
        edit = call("POST", API, {})["id"]
        try:
            releases = call("GET", f"{API}/{edit}/tracks/{TRACK}").get("releases", [])
            for release in releases:
                print("No teste interno:", release.get("name"), release.get("versionCodes"), release["status"])
            if releases:
                call("PUT", f"{API}/{edit}/tracks/{TRACK}", {"track": TRACK, "releases": releases})
                call("POST", f"{API}/{edit}:validate")
        finally:
            call("DELETE", f"{API}/{edit}")
    except PlayError as error:
        sys.exit(f"::error::O Google Play recusou a verificação. {error}")
    print("Chave e acesso ao teste interno conferidos; nada foi publicado")


def store_page():
    folder = pathlib.Path("play/ficha")
    texts = {key: (folder / f"{name}.txt").read_text(encoding="utf-8").strip()
             for key, name in (("title", "nome"), ("shortDescription", "descricao-curta"), ("fullDescription", "descricao-completa"))}
    pictures = {"icon": [folder / "imagens/icone.png"], "featureGraphic": [folder / "imagens/destaque.png"],
                "phoneScreenshots": sorted((folder / "imagens").glob("foto-*.png"))}
    try:
        edit = call("POST", API, {})["id"]
        page = f"{API}/{edit}/listings/pt-BR"
        call("PUT", page, {"language": "pt-BR", **texts})
        for kind, files in pictures.items():
            call("DELETE", f"{page}/{kind}")
            for file in files:
                call("POST", f"/upload{page}/{kind}?uploadType=media", file.read_bytes(), "image/png")
                print("Enviada:", file.name)
        call("POST", f"{API}/{edit}:commit")
    except PlayError as error:
        sys.exit(f"::error::O Google Play recusou a página da loja. {error}")
    print("Página da loja atualizada")


def main(path, version):
    with open(path, "rb") as file:
        bundle = file.read()
    with open("play/novidades.txt", encoding="utf-8") as file:
        notes = file.read().strip()
    if len(notes) > 500:
        sys.exit("::error::play/novidades.txt passa de 500 caracteres, o limite do Google Play")
    try:
        try:
            code, status = send(bundle, version, notes, "completed"), "completed"
        except PlayError as error:
            # The edit was not committed, so the same version can be sent again.
            if "draft app" not in str(error):
                raise
            code, status = send(bundle, version, notes, "draft"), "draft"
    except PlayError as error:
        sys.exit(f"::error::O Google Play recusou o envio. {error}")
    if status == "draft":
        print(f"::warning::Versão {version} ({code}) enviada como rascunho: falta lançar no Play Console")
    else:
        print(f"Versão {version} ({code}) no teste interno")


if __name__ == "__main__":
    TOKEN = sign_in()
    if sys.argv[1:] == ["--verificar"]:
        check()
    elif sys.argv[1:] == ["--ficha"]:
        store_page()
    else:
        main(*sys.argv[1:])
