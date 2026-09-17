# CAREflux Analytics Metric & Data Contract

## Purpose

This contract defines what the analytics layer is allowed to claim from the data currently exposed by the Android domain layer. A metric must be traceable to source records and an explicit time window; the UI must not manufacture trends or attach stronger meanings than the source data supports.

## Time semantics

- All metric periods are half-open: `[startInclusive, endExclusive)`.
- Adjacent comparison periods must have equal duration and no overlap.
- A timestamp exactly at `endExclusive` belongs to the following period, not the current one.
- Rolling-period calculations use an explicit `asOf` timestamp; they must not depend on the device's implicit current time inside a pure metric function.
- Calendar-month semantics and rolling-window semantics are different contracts and must be labelled differently in the UI.

## Revenue

**Source fact:** sales/receipt transaction amounts supplied to the analytics projection.

**Allowed:**
- Revenue for a named period.
- Previous-period revenue for an explicitly defined adjacent period.
- Transaction count for those same periods.
- Percentage change only when the previous value is non-zero; otherwise the result is undefined/null.

**Not allowed without additional source data:**
- Synthetic growth percentages.
- MRR/recurring-revenue terminology for ordinary pharmacy sales.
- Claims that revenue was "lost" because an item was out of stock.
- Profit, margin, or net revenue claims when cost, refunds, discounts, taxes, and other adjustments have not been explicitly modelled.

**Important:** negative transaction amounts may represent refunds/adjustments, but the current analytics contract does not infer that meaning. Refund-aware revenue requires an explicit transaction-type/adjustment contract.

## Customers

**Source fact:** customer `addedAt` timestamps.

**Allowed:**
- New customers added during an explicit period.

**Not equivalent to:** active customers, retained customers, unique purchasing customers, or customer growth unless those source definitions are separately implemented.

## Refills

**Source fact:** refill dates.

**Allowed:**
- Refills due on or before an explicit `asOf` timestamp.
- Future refill dates are not due yet.

**Not equivalent to:** completed refills, medication adherence, adherence rate, or clinical outcomes. Those require refill-completion and/or dispensing/administration evidence.

## Inventory

**Source fact:** current stock quantity and minimum required stock per inventory item.

**Allowed:**
- `stockoutCount`: quantity `<= 0`.
- `lowStockCount`: quantity `> 0` and `<= minimumRequiredStock`.

**Not equivalent to:** stockout duration, lost sales, demand, inventory turnover, days of stock, or financial exposure. Those require time-series stock movement and demand/sales evidence.

## Clinical interventions

**Source fact:** intervention timestamps.

**Allowed:**
- Count of interventions recorded within an explicit period.

**Not equivalent to:** successful interventions, clinical benefit, adherence, or patient outcomes.

## Branch scope

Analytics must consume branch-scoped source streams. A dashboard metric must not combine records from multiple branches unless the product explicitly requests an organization-level aggregate and the aggregation boundary is visible in the contract/UI.

## Presentation rules

Every dashboard metric should expose:

1. a truthful label;
2. the time window or snapshot basis;
3. the source domain;
4. whether the value is observed, calculated, or estimated;
5. an explicit undefined state when the denominator or source evidence is absent.

Estimated metrics must never be presented as observed facts. If a metric cannot be calculated from the current source data, omit it or label it as unavailable rather than inventing a proxy.

## Current implementation gap list

The existing analytics surface still needs integration work to make these contracts the single source of truth for the UI. In particular, the large `AnalyticsTab` surface should be audited for rolling-30-day values presented as calendar-month values, fabricated growth values, MRR terminology, adherence claims derived from refill dates, and stockout/lost-revenue semantics. Integration should be done surgically rather than by expanding the existing monolithic screen.
