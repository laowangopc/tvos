# 简桌面服务端的运行环境镜像：只有 Python 和加密库，程序代码在运行时挂载进来。
# 依赖变了（改了这个文件）才需要重新构建；平时升级只换代码。
#
# 部署工作流优先在服务器上构建（国内服务器通过 BASE、PIP_INDEX 指向国内镜像，几十秒就好），
# 失败时才在 GitHub 上构建好再传过去（跨境传输较慢）。
ARG BASE=python:3.12-slim
FROM ${BASE}
ARG PIP_INDEX=
RUN pip install --no-cache-dir ${PIP_INDEX:+-i $PIP_INDEX} cryptography==43.0.3
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
