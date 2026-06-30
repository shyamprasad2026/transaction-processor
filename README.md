# Transaction Processor

A robust Spring Boot application for processing financial transactions with built-in idempotency, deduplication, and balance management.

## Overview

The Transaction Processor is designed to handle batch financial transactions with the following core guarantees:
- **Idempotency**: Requests are deduplicated by request ID to prevent double-processing
- **Consistency**: Account balances are protected with ACID transaction isolation
- **Ordering**: Transactions are validated for correct sequence ordering
- **Type Safety**: Supports CREDIT, DEBIT, and REVERSAL transaction types
- **Auditability**: Comprehensive logging for all operations

## Architecture

### Layered Design

```
API Layer
    ↓
Service Layer (TransactionProcessingEngine)
    ↓
Repository Layer (Spring Data JPA)
    ↓
Database Layer (H2 Embedded)
```

### Key Components

#### Domain Models
- **TransactionRequest**: Input request with transaction details
- **TransactionResult**: Individual transaction outcome
- **ProcessingSummary**: Batch-level metrics and results

#### Entities
- **AccountBalance**: Current account balance and state
- **IdempotencyRegistry**: Request ID tracking for deduplication
- **TransactionStateStore**: Transaction history and sequence tracking

#### Service Layer
- **TransactionProcessingEngine**: Orchestrates the batch processing pipeline

## Design Principles

### 1. Isolation & ACID Compliance
- Each transaction is processed in a separate `@Transactional(propagation = REQUIRES_NEW)` context
- This ensures that:
  - Concurrent requests don't interfere with each other
  - Failed transactions don't affect the batch outcome
  - Each transaction achieves atomicity (all-or-nothing)

### 2. Two-Tier Deduplication Strategy

**Tier 1: Request ID (Idempotency Key)**
- First check: Has this request ID been seen before?
- Use case: Client retries due to network timeouts
- If found: Return DUPLICATE immediately (safe to retry)

**Tier 2: Transaction ID (Business Logic)**
- Second check: Has this transaction ID been processed?
- Use case: Same transaction submitted with different request IDs
- If found: Return DUPLICATE and record the idempotency mapping

### 3. Sequence Number Validation
- Transactions can carry a sequence number for ordering guarantee
- If a transaction with a lower sequence number arrives after a higher one, it's rejected
- Prevents out-of-order message processing issues

### 4. Balance Management
- Accounts are auto-created with zero balance if they don't exist
- DEBIT transactions validate sufficient funds before deduction
- Balance updates use BigDecimal for precision (no floating-point errors)

## Transaction Types

### CREDIT
- Adds amount to account balance
- No prerequisites
- Example: Deposit, payment received

### DEBIT
- Subtracts amount from account balance
- Requires sufficient funds (balance >= amount)
- Example: Withdrawal, payment sent

### REVERSAL
- Treated like CREDIT (adds to balance)
- Used to reverse a previous debit transaction
- Example: Refund, chargeback

## Processing Pipeline

1. **Validation**: Check all required fields are present and valid
2. **Request ID Deduplication**: Detect retry of same request
3. **Transaction ID Deduplication**: Detect duplicate business transaction
4. **Sequence Validation**: Ensure correct ordering
5. **Ledger Update**: Apply balance changes
6. **State Recording**: Track transaction for future deduplication
7. **Idempotency Recording**: Track request ID for future retries

## Key Assumptions

### Functional Assumptions
1. **Request IDs are globally unique** - Each API request has a unique identifier
2. **Transaction IDs are unique per account** - No two transactions share the same ID
3. **Sequence numbers are monotonic** - If present, they increase for each transaction
4. **Amount precision is BigDecimal** - Floating-point errors are unacceptable
5. **Transactions are independent** - One transaction's failure doesn't cascade

### Operational Assumptions
1. **Database is reliable** - H2 embedded database with file-based persistence
2. **Network calls are transient** - Timeouts/retries are expected (hence idempotency)
3. **Clock is reasonably synchronized** - Event times are used for audit trails
4. **Single instance deployment** - No distributed transaction coordination
5. **Batch sizes are reasonable** - Typically 10-1000 transactions per batch

## API Usage

### Request Structure
```json
{
  "transactionId": "TXN-1001",
  "accountId": "ACC-101",
  "transactionType": "CREDIT",
  "amount": 100.00,
  "currency": "USD",
  "sequenceNumber": 1,
  "eventTime": "2026-06-30T18:50:00Z",
  "requestId": "REQ-1",
  "status": "RECEIVED"
}
```

### Response Structure
```json
{
  "totalReceived": 2,
  "uniqueProcessed": 2,
  "duplicatesDetected": 0,
  "failedRecords": 0,
  "processedTransactions": [
    {
      "transactionId": "TXN-1001",
      "requestId": "REQ-1",
      "status": "PROCESSED",
      "failureReason": null
    },
    {
      "transactionId": "TXN-1002",
      "requestId": "REQ-2",
      "status": "PROCESSED",
      "failureReason": null
    }
  ]
}
```

### Status Values
- **PROCESSED**: Transaction successfully applied to ledger
- **DUPLICATE**: Transaction was a duplicate (idempotent - safe to retry)
- **FAILED**: Transaction failed validation or business rules

## Validation Rules

### Mandatory Fields
- `transactionId` - Unique identifier for this transaction
- `requestId` - Idempotency key (unique per API call)
- `accountId` - Target account identifier
- `transactionType` - One of: CREDIT, DEBIT, REVERSAL
- `amount` - Must be positive decimal number

### Business Rules
- `amount > 0` - Amount must be positive
- `balance >= amount` (for DEBIT) - Sufficient funds required
- `sequenceNumber >= lastSequenceNumber` - Ordering constraint

## Error Handling

### Graceful Degradation
- Exceptions during transaction processing don't crash the batch
- Failed transaction logged with full exception details
- Batch continues processing remaining transactions

### Logging Strategy
- **ERROR**: System exceptions (database connectivity, runtime errors)
- **WARN**: Business logic violations (validation failures, insufficient funds)
- **INFO**: Successful operations (transaction committed, duplicates detected)

### Token Obfuscation
- Request IDs and sensitive data obfuscated in logs (e.g., REQ-1 → RE####-1)
- Prevents sensitive information leakage in log files

## Testing

### Test Coverage
12 comprehensive test cases covering:
- Happy path (valid CREDIT + DEBIT)
- Duplicate request ID detection
- Duplicate transaction ID detection
- Validation failures (null fields, invalid amounts)
- Business rule enforcement (insufficient funds)
- Transaction type support (CREDIT, DEBIT, REVERSAL)
- Sequence number validation
- Empty batch handling
- Complex mixed scenarios

### Running Tests
```bash
mvn clean test
```

## Database Schema

### AccountBalance
- `account_id` (PRIMARY KEY)
- `current_balance` (DECIMAL)

### IdempotencyRegistry
- `request_id` (PRIMARY KEY)
- `transaction_id` (FOREIGN KEY)
- `recorded_at` (TIMESTAMP)

### TransactionStateStore
- `transaction_id` (PRIMARY KEY)
- `status` (VARCHAR)
- `last_executed_sequence` (LONG)

## Scaling Considerations

### Current Limitations
- Single-instance deployment only
- No distributed transaction support
- In-memory batch processing

### Future Enhancements
- Message queue integration (RabbitMQ, Kafka) for async processing
- Distributed transaction coordination (2PC, event sourcing)
- Horizontal scaling with shared database
- Read replicas for reporting

## Best Practices

### For API Clients
1. Always provide a unique `requestId` for each API call
2. Implement exponential backoff for retries
3. Handle DUPLICATE status gracefully (idempotent)
4. Validate amounts on client side before submission

### For Operations
1. Monitor transaction processing latency
2. Alert on high duplicate rates (indicates client retry issues)
3. Monitor account balance anomalies
4. Archive old transaction records regularly

### For Development
1. Run full test suite before deployment
2. Keep sequence numbers monotonic within an account
3. Use consistent currency codes
4. Log all boundary conditions (zero balance, max amount)

## Configuration

### Application Properties
```properties
# Database (H2)
spring.datasource.url=jdbc:h2:file:./data/tx_engine
spring.datasource.driverClassName=org.h2.Driver
spring.jpa.database-platform=org.hibernate.dialect.H2Dialect

# JPA
spring.jpa.hibernate.ddl-auto=create-drop
spring.jpa.show-sql=false
```

### Transaction Isolation
- **Default**: READ_COMMITTED
- **Per Transaction**: REQUIRES_NEW propagation ensures isolation

## Deployment

### Build
```bash
mvn clean install
```

### Run
```bash
java -jar target/transaction-processor-1.0.0.jar
```

### Health Check
```bash
curl http://localhost:8080/actuator/health
```

## Support

For issues or questions about the transaction processor, refer to:
- Test cases in `src/test/java` for usage examples
- JavaDoc comments in source code for API details
- This README for design rationale
