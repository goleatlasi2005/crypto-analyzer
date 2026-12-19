#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "Usage: BACKTEST_SPLIT_INDEX=1393 $0 /absolute/path/BTCUSDT_5m.csv"
  exit 2
fi

export BACKTEST_CSV="$1"
export BACKTEST_SPLIT_INDEX="${BACKTEST_SPLIT_INDEX:-1393}"
export BACKTEST_FEE_RATE="${BACKTEST_FEE_RATE:-0.001}"
export BACKTEST_SLIPPAGE_RATE="${BACKTEST_SLIPPAGE_RATE:-0.0005}"
export BACKTEST_MAX_HOLDING="${BACKTEST_MAX_HOLDING:-48}"

gradle :app:testDebugUnitTest --tests com.cryptoanalyzer.KotlinBacktestParityDiagnosticTest
echo "Trade-level output: app/build/diagnostics/BTCUSDT_5m_kotlin_trades.csv"

# Diagnostic-only helper; it does not modify app runtime behavior.
