"""端到端冒烟检查：对运行中的服务跑一遍核心接口。

用法：
    python scripts/smoke.py --token <全局或成员 Token> --admin-password <管理员密码>
"""

from __future__ import annotations

import argparse
import sys

import httpx


def check(name: str, ok: bool, detail: str = "") -> bool:
    print(f"{'PASS' if ok else 'FAIL'}  {name}{('  -> ' + detail) if detail and not ok else ''}")
    return ok


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:10890")
    parser.add_argument("--token", default="", help="公共 API Token；留空则跳过需要鉴权的检查")
    parser.add_argument("--admin-user", default="admin")
    parser.add_argument("--admin-password", default="", help="管理员密码；留空则跳过管理台检查")
    args = parser.parse_args()

    results: list[bool] = []
    headers = {"X-API-Token": args.token} if args.token else {}

    with httpx.Client(base_url=args.base, timeout=30) as client:
        response = client.get("/v1/health")
        results.append(check("健康检查", response.status_code == 200, response.text[:120]))

        if args.token:
            response = client.get(
                "/v1/search", params={"keyword": "周杰伦", "num": 1}, headers=headers
            )
            payload = response.json() if response.status_code == 200 else {}
            results.append(
                check("搜索原样透传", payload.get("code") == 0 and "data" in payload, response.text[:120])
            )

            mid = "0027oMO61wWi55"
            response = client.get(f"/v1/lyric/{mid}", headers=headers)
            content_type = response.headers.get("content-type", "")
            results.append(
                check(
                    "歌词 XML",
                    response.status_code == 200 and "xml" in content_type,
                    f"{response.status_code} {content_type}",
                )
            )

            response = client.get(f"/v1/song/{mid}", headers=headers)
            results.append(check("歌曲详情", response.status_code == 200, response.text[:120]))

            response = client.post(
                "/v1/cgi",
                headers=headers,
                json={
                    "module": "music.search.SearchCgiService",
                    "method": "DoSearchForQQMusicMobile",
                    "param": {
                        "searchid": "1",
                        "query": "晴天",
                        "search_type": 0,
                        "num_per_page": 1,
                        "page_num": 1,
                    },
                },
            )
            results.append(check("通用 CGI 透传", response.status_code == 200, response.text[:120]))

            response = client.get("/v1/search", params={"keyword": "周杰伦"})
            results.append(check("无 Token 拒绝", response.status_code == 401, str(response.status_code)))

        if args.admin_password:
            response = client.post(
                "/admin/api/auth/login",
                json={"username": args.admin_user, "password": args.admin_password},
            )
            results.append(check("管理员登录", response.status_code == 200, response.text[:120]))

            response = client.get("/admin/api/overview")
            results.append(check("管理台概览", response.status_code == 200, response.text[:120]))

            response = client.get("/admin/api/users")
            results.append(check("成员列表", response.status_code == 200, response.text[:120]))

            response = client.get("/api/docs")
            results.append(check("对接文档", response.status_code == 200 and len(response.text) > 100))

            response = client.get("/admin/docs")
            results.append(
                check(
                    "管理台文档页",
                    response.status_code == 200 and "text/html" in response.headers.get("content-type", ""),
                )
            )

        response = client.get("/")
        results.append(
            check("前台首页", response.status_code == 200 and "text/html" in response.headers.get("content-type", ""))
        )

        response = client.get("/admin/")
        results.append(
            check(
                "管理台首页",
                response.status_code == 200 and "text/html" in response.headers.get("content-type", ""),
            )
        )

    print(f"\n{sum(results)}/{len(results)} 通过")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
