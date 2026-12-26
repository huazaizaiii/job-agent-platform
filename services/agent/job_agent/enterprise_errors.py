"""Shared failure contract for enterprise connectors and session adapters."""


class EnterpriseError(Exception):
    def __init__(self, message: str, code: str = "SOURCE_UNAVAILABLE"):
        super().__init__(message)
        self.code = code
