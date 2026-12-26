"""Reject local import cycles even when a function-level import delays initialization."""

import ast
from graphlib import TopologicalSorter
from importlib.util import resolve_name
from pathlib import Path

import job_agent


def test_internal_modules_have_no_import_cycles():
    root = Path(job_agent.__file__).parent
    modules = {}
    for path in root.rglob("*.py"):
        name = ".".join(path.relative_to(root.parent).with_suffix("").parts)
        modules[name.removesuffix(".__init__")] = path

    graph = TopologicalSorter()
    for name, path in modules.items():
        package = name if path.name == "__init__.py" else name.rpartition(".")[0]
        for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
            if isinstance(node, ast.Import):
                imports = [alias.name for alias in node.names]
            elif isinstance(node, ast.ImportFrom):
                base = resolve_name("." * node.level + (node.module or ""), package)
                imports = [base, *(f"{base}.{alias.name}" for alias in node.names)]
            else:
                continue
            graph.add(name, *(dep for dep in imports if dep in modules and dep != name))

    graph.prepare()  # Raises CycleError with the chain of offending module names.
