"""Convert an isolation forest to ONNX as one tree ensemble.

skl2onnx writes several nodes per tree. For 100 trees that is a graph of 2,711 nodes, which took 2.7 ms per transaction
(MEASURED, laptop, p50). One TreeEnsembleRegressor gives the same result in a fraction of that time.
"""
import numpy as np
from onnx import TensorProto, checker, helper


def path_length(n):
    """Average path length of an unsuccessful search in a binary search tree of n rows (Liu et al., 2008)."""
    n = np.asarray(n, dtype=float)
    return np.where(n <= 1, 0.0, np.where(n == 2, 1.0, 2 * (np.log(np.maximum(n, 3) - 1) + np.euler_gamma) - 2 * (np.maximum(n, 3) - 1) / np.maximum(n, 3)))


def at_most(threshold):
    """The largest 32-bit number that is not above the threshold, so that x <= threshold keeps its meaning."""
    t = np.float32(threshold)
    return float(np.nextafter(t, np.float32(-np.inf)) if float(t) > threshold else t)


def convert(imputer, forest, width):
    a = {k: [] for k in ("nodes_treeids", "nodes_nodeids", "nodes_featureids", "nodes_values", "nodes_modes", "nodes_truenodeids", "nodes_falsenodeids", "target_treeids", "target_nodeids", "target_ids", "target_weights")}
    for number, estimator in enumerate(forest.estimators_):
        t = estimator.tree_
        depth = np.zeros(t.node_count)
        for i in range(t.node_count):
            leaf = t.children_left[i] < 0
            a["nodes_treeids"].append(number)
            a["nodes_nodeids"].append(i)
            a["nodes_featureids"].append(0 if leaf else int(t.feature[i]))
            a["nodes_values"].append(0.0 if leaf else at_most(t.threshold[i]))
            a["nodes_modes"].append("LEAF" if leaf else "BRANCH_LEQ")
            a["nodes_truenodeids"].append(0 if leaf else int(t.children_left[i]))
            a["nodes_falsenodeids"].append(0 if leaf else int(t.children_right[i]))
            if leaf:
                a["target_treeids"].append(number)
                a["target_nodeids"].append(i)
                a["target_ids"].append(0)
                a["target_weights"].append(float(depth[i] + path_length(t.n_node_samples[i])))
            else:
                depth[t.children_left[i]] = depth[t.children_right[i]] = depth[i] + 1
    scale = -1 / (len(forest.estimators_) * float(path_length(forest.max_samples_)))
    constant = lambda name, v: helper.make_tensor(name, TensorProto.FLOAT, [1], [v])  # noqa: E731
    nodes = [helper.make_node("Imputer", ["input"], ["filled"], domain="ai.onnx.ml", imputed_value_floats=[float(v) for v in imputer.statistics_], replaced_value_float=float("nan")),
             helper.make_node("TreeEnsembleRegressor", ["filled"], ["depth"], domain="ai.onnx.ml", n_targets=1, aggregate_function="SUM", post_transform="NONE", **a),
             helper.make_node("Mul", ["depth", "scale"], ["exponent"]),
             helper.make_node("Pow", ["two", "exponent"], ["anomaly"]),
             helper.make_node("Add", ["anomaly", "offset"], ["negative"]),
             helper.make_node("Neg", ["negative"], ["scores"])]  # like decision_function: lower is stranger
    graph = helper.make_graph(nodes, "isolation_forest", [helper.make_tensor_value_info("input", TensorProto.FLOAT, [None, width])],
                              [helper.make_tensor_value_info("scores", TensorProto.FLOAT, [None, 1])], [constant("scale", scale), constant("two", 2.0), constant("offset", float(forest.offset_))])
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 15), helper.make_opsetid("ai.onnx.ml", 3)], ir_version=8)
    checker.check_model(model)
    return model
