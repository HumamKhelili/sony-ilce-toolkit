# Injection Engine & Safety Boundaries

## Overview
The Injection Engine module provides architectural interfaces for advanced camera enhancements and service mode operations. Given the sensitive nature of camera firmware modifications, the injection engine enforces rigorous safety boundaries.

## Architecture & Implementations

### 1. `InjectionService` Interface
- Defines the core contract for executing service commands, loading diagnostic modules, and retrieving injection status.

### 2. `MockInjectionService`
- Provides simulated injection responses, mock success states, and test data.
- Used exclusively for UI testing, development preview modes, and safe demonstration without connected hardware.

### 3. `NotImplementedInjectionService`
- Default fallback implementation for production environments where actual firmware modification or service mode entry is disabled or unsupported.
- Throws explicit `UnsupportedOperationException` for any unverified or potentially destructive operation.

---

## Safety Invariants
- **No Magic / Speculative Payloads**: The application contains no hardcoded exploit payloads, unauthorized firmware patches, or undocumented USB control sequences.
- **Hardware Protection**: Prevents accidental bricking or warranty voiding by walling off speculative firmware execution behind explicit stub/mock interfaces.
