#!/usr/bin/env python3
"""核对真实构建产物，整理 GitHub Release 附件并生成 SHA-256 清单。"""

import argparse
import hashlib
import json
import pathlib
import re
import shutil
import zipfile


ROOT = pathlib.Path(__file__).resolve().parents[1]


def require_file(path):
    """缺少附件时立即失败，不发布空文件或不完整的交付包。"""
    if not path.is_file() or path.stat().st_size == 0:
        raise ValueError(f'缺少或为空的发布文件：{path}')
    return path


def version(pattern, file):
    """从实际构建配置读取版本，不把 App 版本混用为客户端 JAR 版本。"""
    match = re.search(pattern, file.read_text(encoding='utf-8'))
    if match is None:
        raise ValueError(f'无法读取版本：{file}')
    return match.group(1)


def prepare(output):
    """验证 JAR、双语指南及 ZIP 的同一性，再复制六项发布附件。"""
    app_version = version(r"getOrElse\('([0-9]+\.[0-9]+\.[0-9]+)'\)", ROOT / 'app/build.gradle')
    app_code = int(version(r'\bversionCode\s+([1-9][0-9]*)\b', ROOT / 'app/build.gradle'))
    client_version = version(r"def clientVersion = '([0-9]+\.[0-9]+\.[0-9]+)'", ROOT / 'huoyanReceiptClient/build.gradle')
    client_name = f'huoyan-receipt-client-{client_version}'
    apk = require_file(ROOT / f'app/build/outputs/apk/release/huoyan-receipt-{app_version}-release.apk')
    metadata = json.loads(require_file(apk.parent / 'output-metadata.json').read_text(encoding='utf-8'))
    outputs = metadata.get('elements', [])
    if (metadata.get('applicationId') != 'cc.huoyan.opensource.receipt' or metadata.get('variantName') != 'release'
            or len(outputs) != 1 or outputs[0].get('versionName') != app_version
            or outputs[0].get('versionCode') != app_code or outputs[0].get('outputFile') != apk.name):
        raise ValueError('APK 构建元数据与源码版本、包名或发布变体不一致')
    jar = require_file(ROOT / f'huoyanReceiptClient/build/outputs/jar/{client_name}.jar')
    used_jar = require_file(ROOT / f'app/src/main/libs/{client_name}.jar')
    archive = require_file(ROOT / f'huoyanReceiptClient/build/distributions/{client_name}.zip')
    guides = [require_file(ROOT / f'app/src/main/libs/{client_name}-integration-guide.{language}.docx')
              for language in ('zh-CN', 'en')]
    if used_jar.read_bytes() != jar.read_bytes():
        raise ValueError('App 使用的 JAR 与本次构建不一致，请先更新并提交 JAR')
    for guide in guides:
        with zipfile.ZipFile(guide) as document:
            if document.testzip() or 'word/document.xml' not in document.namelist():
                raise ValueError(f'Word 指南损坏：{guide.name}')
    with zipfile.ZipFile(archive) as distribution:
        if distribution.testzip():
            raise ValueError('客户端 ZIP 损坏')
        if distribution.read(f'libs/{jar.name}') != jar.read_bytes():
            raise ValueError('ZIP 内客户端 JAR 与构建不一致')
        for guide in guides:
            if distribution.read(f'docs/{guide.name}') != guide.read_bytes():
                raise ValueError(f'ZIP 内指南与源码不一致：{guide.name}')
        entries = distribution.namelist()
        for dependency in ('gson-', 'Java-WebSocket-', 'slf4j-api-'):
            if not any(path.startswith('libs/' + dependency) and path.endswith('.jar') for path in entries):
                raise ValueError(f'ZIP 缺少运行时依赖：{dependency}')
        for required in ('README.md', 'consumer-rules.pro', 'LICENSE', 'THIRD_PARTY_NOTICES.md',
                         'samples/ReceiptClientExample.java', 'INTEGRATION_GUIDE.md', 'INTEGRATION_GUIDE.en.md'):
            if required not in entries:
                raise ValueError(f'ZIP 缺少接入文件：{required}')
    assets = [apk, archive, jar, *guides]
    expected = {path.name for path in assets} | {'SHA256SUMS'}
    output.mkdir(parents=True, exist_ok=True)
    if any(path.name not in expected for path in output.iterdir()):
        raise ValueError('附件目录包含非本次构建文件，请选择独立输出目录')
    for path in assets:
        target = output / path.name
        if path.resolve() != target.resolve():
            shutil.copyfile(path, target)
    checksums = []
    for path in sorted(assets, key=lambda item: item.name):
        target = output / path.name
        checksums.append(f'{hashlib.sha256(target.read_bytes()).hexdigest()}  {target.name}\n')
    (output / 'SHA256SUMS').write_text(''.join(checksums), encoding='utf-8', newline='\n')
    print(f'App {app_version} / JAR {client_version}，已核对并生成 {len(expected)} 项附件：{output}')
    for name in sorted(expected):
        print(f'{name}\t{(output / name).stat().st_size} bytes')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=pathlib.Path, default=ROOT / 'build/distributions/release')
    arguments = parser.parse_args()
    prepare(arguments.output.resolve())
