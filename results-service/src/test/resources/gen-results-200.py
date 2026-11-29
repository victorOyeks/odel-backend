# Generates the 200-student results fixture with expected values worked out here (Python Decimal), independently of the Java engine.
# Run: python3 gen-results-200.py results-200-courses.csv results-200-students.csv (from this folder; the seed keeps the files the same).
import random, sys
from decimal import Decimal, ROUND_HALF_UP

random.seed(20261129)
BANDS = [("A", 70, 100, 5), ("B", 60, 69, 4), ("C", 50, 59, 3), ("D", 45, 49, 2), ("E", 40, 44, 1), ("F", 0, 39, 0)]
COURSES = [("CSC 201", 3), ("CSC 203", 3), ("CSC 205", 2), ("GST 201", 2), ("STA 201", 3), ("CSC 209", 2), ("MTH 211", 3)]

def band(t):
    for g, lo, hi, p in BANDS:
        if lo <= t <= hi: return g, p

def q2(x): return x.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)

out_courses = ["student,course,units,ca,exam,exam_max,decision,expected_total,expected_grade,expected_point"]
out_students = ["student,prior,expected_units,expected_points,expected_gpa,expected_cgpa,expected_standing,expected_carry_overs"]
for i in range(1, 201):
    sid = "S%03d" % i
    # earlier results: 0-2 semesters of 18 units, points chosen per course
    prior = []
    for sem in range(random.choice([0, 1, 2])):
        for code, units in [("P%d01" % sem, 3), ("P%d02" % sem, 3), ("P%d03" % sem, 3), ("P%d04" % sem, 3), ("P%d05" % sem, 2), ("P%d06" % sem, 2), ("P%d07" % sem, 2)]:
            prior.append((code, units, random.choice([0, 1, 1, 2, 3, 3, 4, 4, 5, 5]) if i % 17 else random.choice([0, 0, 1])))
    units = points = 0
    failed = []
    for code, cu in COURSES:
        ca = Decimal(random.randint(0, 60)) / 2            # halves allowed, 0-30
        exam_max = random.choice([70, 70, 70, 100])
        exam = Decimal(random.randint(0, exam_max * 2)) / 2
        if i % 13 == 0 and code == "CSC 205": exam = None
        decision = ""
        if exam is None:
            decision = "ABSENT" if i % 26 == 0 else "INCOMPLETE"
        if exam is None and decision == "INCOMPLETE":
            out_courses.append(f"{sid},{code},{cu},{ca},,{exam_max},INCOMPLETE,,I,")
            continue
        scaled = Decimal(0) if exam is None else (exam if exam_max == 70 else q2(exam * 70 / exam_max))
        total = int((ca + scaled).quantize(Decimal("1"), rounding=ROUND_HALF_UP))
        g, p = band(total)
        units += cu
        points += cu * p
        if p == 0: failed.append(code)
        out_courses.append(f"{sid},{code},{cu},{ca},{'' if exam is None else exam},{exam_max},{decision},{total},{g},{p}")
    pu = sum(u for _, u, _ in prior); pp = sum(u * p for _, u, p in prior)
    gpa = q2(Decimal(points) / units) if units else Decimal("0.00")
    cgpa = q2(Decimal(points + pp) / (units + pu)) if units + pu else Decimal("0.00")
    # standing: probation below 1.00, withdraw after two probation semesters in a row (earlier semesters count)
    streak = 0
    sems = {}
    for code, u, p in prior: sems.setdefault(code[1], []).append((u, p))
    cu_ = cp_ = 0
    for k in sorted(sems):
        cu_ += sum(u for u, _ in sems[k]); cp_ += sum(u * p for u, p in sems[k])
        c = q2(Decimal(cp_) / cu_)
        streak = streak + 1 if c < Decimal("1.00") else 0
    cu_ += units; cp_ += points
    c = q2(Decimal(cp_) / cu_) if cu_ else Decimal("0.00")
    if cu_ and c < Decimal("1.00"):
        streak += 1
        standing = "WITHDRAW" if streak >= 2 else "PROBATION"
    else:
        standing = "GOOD"
    # carry-overs: failed earlier and not passed since (earlier codes never repeat here), plus failed now
    outstanding = [code for code, u, p in prior if p == 0] + failed
    prior_s = ";".join(f"{code}:{u}:{p}" for code, u, p in prior)
    out_students.append(f"{sid},{prior_s},{units},{points},{gpa},{cgpa},{standing},{'|'.join(outstanding)}")

open(sys.argv[1], "w").write("\n".join(out_courses) + "\n")
open(sys.argv[2], "w").write("\n".join(out_students) + "\n")
